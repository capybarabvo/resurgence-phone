//! The bridge of Resurgence Phone, for Cloudflare Workers.
//!
//! * `/v2/phone`: a WebSocket for each phone. Friend requests and the first contact between two phones pass here,
//!   and the packets of group members who are not friends of each other. Everything is sealed by the phones:
//!   the bridge only sees which key talks to which key.
//! * `/v3/login` and the like: the accounts, see `people`.
//! * `/v3/public/...`: the Instacraft of everybody. Reading is free, writing needs an account.
//! * `/v3/ask`: the AI of the phone, for who has an account.
//! * `/v1/events` and `/v1/photo/<hash>`: the sealed posts of Instacraft, a separate store for each access code.
//!
//! Messages are binary: one byte for the kind, the address, then the sealed bytes, passed on without a copy in between.

use sha2::{Digest, Sha256};
use worker::*;

mod ask;
mod hub;
mod people;
mod space;

pub(crate) type Id = [u8; 16];

pub(crate) fn sha(data: &[u8]) -> [u8; 32] {
    Sha256::digest(data).into()
}

pub(crate) fn hex(data: &[u8]) -> String {
    const DIGITS: &[u8; 16] = b"0123456789abcdef";
    let mut out = String::with_capacity(data.len() * 2);
    for b in data {
        out.push(DIGITS[(b >> 4) as usize] as char);
        out.push(DIGITS[(b & 15) as usize] as char);
    }
    out
}

pub(crate) fn unhex<const N: usize>(s: &str) -> Option<[u8; N]> {
    let raw = s.as_bytes();
    if raw.len() != N * 2 {
        return None;
    }
    let digit = |c: u8| (c as char).to_digit(16).map(|v| v as u8);
    let mut out = [0; N];
    for (i, o) in out.iter_mut().enumerate() {
        *o = digit(raw[i * 2])? << 4 | digit(raw[i * 2 + 1])?;
    }
    Some(out)
}

pub(crate) fn now() -> i64 {
    Date::now().as_millis() as i64
}

pub(crate) fn empty(status: u16) -> Result<Response> {
    Ok(Response::empty()?.with_status(status))
}

#[event(fetch)]
async fn fetch(req: Request, env: Env, _ctx: Context) -> Result<Response> {
    let path = req.path();
    if path == "/v2/phone" {
        if req.headers().get("Upgrade")?.as_deref() != Some("websocket") {
            return empty(426);
        }
        return env.durable_object("HUB")?.id_from_name("hub")?.get_stub()?.fetch_with_request(req).await;
    }
    if path == "/v1/events" || path.starts_with("/v1/photo/") {
        let token = req.headers().get("X-Token")?.unwrap_or_default();
        if !(32..=80).contains(&token.len()) || !token.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'-' || c == b'_') {
            return empty(403);
        }
        let name = hex(&sha(token.as_bytes()));
        return env.durable_object("SPACE")?.id_from_name(&name)?.get_stub()?.fetch_with_request(req).await;
    }
    if path.starts_with("/v3/public/") {
        return public(req, env, &path).await;
    }
    if path == "/v3/ask" {
        return ask::ask(req, env).await;
    }
    if path.starts_with("/v3/") && path != "/v3/check" && path != "/v3/asks" {
        return env.durable_object("PEOPLE")?.id_from_name("people")?.get_stub()?.fetch_with_request(req).await;
    }
    if path == "/" {
        return Response::ok("Resurgence Phone bridge");
    }
    empty(404)
}

/// The Instacraft of everybody. Names cannot be borrowed there: they must be the ones of the account that writes.
async fn public(mut req: Request, env: Env, path: &str) -> Result<Response> {
    #[derive(serde::Deserialize)]
    struct Person {
        name: String,
        sign: String,
    }
    #[derive(serde::Deserialize)]
    struct Said {
        name: String,
        game: String,
    }
    let space = env.durable_object("SPACE")?.id_from_name("public")?.get_stub()?;
    if req.method() == Method::Get {
        return space.fetch_with_request(req).await;
    }
    let id = req.headers().get("X-Id")?.unwrap_or_default();
    let mut headers = Headers::new();
    for name in ["X-Id", "X-Auth", "CF-Connecting-IP"] {
        headers.set(name, &req.headers().get(name)?.unwrap_or_default())?;
    }
    let check = Request::new_with_init("https://people/v3/check", RequestInit::new().with_headers(headers))?;
    let mut answer = env.durable_object("PEOPLE")?.id_from_name("people")?.get_stub()?.fetch_with_request(check).await?;
    if answer.status_code() != 200 {
        return empty(answer.status_code());
    }
    let who: Person = answer.json().await?;
    let body = if req.method() == Method::Post { req.bytes().await? } else { Vec::new() };
    if path == "/v3/public/events" {
        // key of the author, signature, then what happened
        let fits = body.len() > 96 && hex(&body[..32]) == who.sign && serde_json::from_slice::<Said>(&body[96..]).is_ok_and(|s| s.name == who.name && s.game == id);
        if !fits {
            return empty(403);
        }
    }
    headers = Headers::new();
    headers.set("X-By", &id)?;
    headers.set("X-Owner", &req.headers().get("X-Owner")?.unwrap_or_default())?;
    let mut init = RequestInit::new();
    init.with_method(req.method()).with_headers(headers);
    if !body.is_empty() {
        init.with_body(Some(js_sys::Uint8Array::from(&body[..]).into()));
    }
    space.fetch_with_request(Request::new_with_init(req.url()?.as_str(), &init)?).await
}
