//! The AI of the phone: a question comes in, the model of Workers AI answers. Nothing is kept here.

use super::*;
use serde_json::{json, Value};

/// The most capable one that the free plan can answer more than a hundred questions a day with.
const MODEL: &str = "@cf/openai/gpt-oss-120b";
const MAX_BODY: usize = 40_000;
const MAX_LINES: usize = 12;
const MAX_LETTERS: usize = 8_000;

#[derive(serde::Deserialize)]
struct Line {
    mine: bool,
    text: String,
}

#[derive(serde::Deserialize)]
struct Asked {
    /// Language of the game, two or three letters.
    lang: String,
    /// The time where the player is.
    now: String,
    talk: Vec<Line>,
}

impl Asked {
    fn fits(&self) -> bool {
        (2..=3).contains(&self.lang.len())
            && self.lang.bytes().all(|c| c.is_ascii_lowercase())
            && self.now.len() <= 32
            && self.now.bytes().all(|c| c.is_ascii_digit() || b"-:T.".contains(&c))
            && (1..=MAX_LINES).contains(&self.talk.len())
            && self.talk.last().is_some_and(|l| l.mine && !l.text.trim().is_empty())
            && self.talk.iter().map(|l| l.text.chars().count()).sum::<usize>() <= MAX_LETTERS
    }
}

pub async fn ask(mut req: Request, env: Env) -> Result<Response> {
    if req.method() != Method::Post {
        return empty(405);
    }
    let body = req.bytes().await?;
    if body.len() > MAX_BODY {
        return empty(413);
    }
    let Some(asked) = serde_json::from_slice::<Asked>(&body).ok().filter(Asked::fits) else {
        return empty(400);
    };
    // the account is checked, and the question counted, before anything is spent
    let headers = Headers::new();
    for name in ["X-Id", "X-Auth", "CF-Connecting-IP"] {
        headers.set(name, &req.headers().get(name)?.unwrap_or_default())?;
    }
    let count = Request::new_with_init("https://people/v3/asks", RequestInit::new().with_headers(headers))?;
    let status = env.durable_object("PEOPLE")?.id_from_name("people")?.get_stub()?.fetch_with_request(count).await?.status_code();
    if status != 200 {
        return empty(status);
    }
    let rules = format!(
        "You are the assistant inside Resurgence Phone, a phone in Minecraft. You know a lot about everything, not only the game. \
         Think carefully and give correct, direct answers; say so when you are not sure or when it may have changed since you were trained: you cannot look at the internet or at the game. \
         Answer in the language of the question; when that is not clear, in the language with the code \"{}\". \
         The screen is small and the answer is read aloud: write plain sentences, without Markdown, tables, LaTeX or emoji, and use at most 120 words unless the player asks for more. \
         Never write out song lyrics or long passages of books: describe them. Players can be very young: keep it suitable for them. Local time of the player: {}.",
        asked.lang, asked.now
    );
    let mut messages = vec![json!({"role": "system", "content": rules})];
    messages.extend(asked.talk.iter().map(|l| json!({"role": if l.mine { "user" } else { "assistant" }, "content": l.text})));
    let answer = env.ai("AI")?.run::<_, Value>(MODEL, json!({"messages": messages, "max_tokens": 3000, "reasoning_effort": "medium"})).await;
    match answer {
        Ok(v) => match v["choices"][0]["message"]["content"].as_str().map(str::trim) {
            Some(text) if !text.is_empty() => Response::ok(text),
            _ => {
                // never the words, only the shape
                console_error!("AI: no text, finished with {}", v["choices"][0]["finish_reason"]);
                empty(502)
            }
        },
        Err(e) => {
            console_error!("AI: {e}");
            // the free allocation of the day is used up, or the model has too much to do
            empty(503)
        }
    }
}
