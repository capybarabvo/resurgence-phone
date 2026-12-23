//! Where the phones meet: one object for everybody, always in memory, so a packet goes out in the moment it comes in.

use super::*;
use futures_util::StreamExt;
use hmac::{Hmac, Mac};
use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::rc::Rc;
use x25519_dalek::{PublicKey, StaticSecret};

const HELLO: u8 = 0;
const READY: u8 = 1;
const SIGNAL: u8 = 2;
/// A signal that waits here when the other phone is off.
const LETTER: u8 = 3;
const RELAY: u8 = 4;
const ABSENT: u8 = 5;

const MAX_MESSAGE: usize = 40_000;
const MAX_LETTER: usize = 1_024;
const MAX_LETTERS: i64 = 30;
const KEEP: i64 = 30 * 24 * 3600 * 1000;
/// For each phone and second.
const MAX_RATE: u32 = 600;
const MAX_BYTES: usize = 4_000_000;
const MAX_PHONES: usize = 5_000;

type Key = [u8; 32];

/// The line of a phone that has proved who it is.
struct Seat {
    ws: WebSocket,
    key: Key,
    id: Id,
    /// Tells this line from a newer one of the same phone.
    number: u64,
    second: Cell<u64>,
    count: Cell<u32>,
    bytes: Cell<usize>,
}

struct Room {
    sql: SqlStorage,
    seats: RefCell<HashMap<Id, Rc<Seat>>>,
    lines: Cell<u64>,
    open: Cell<usize>,
}

#[durable_object]
pub struct Hub {
    room: Rc<Room>,
}

fn id_of(key: &Key) -> Id {
    let mut id = [0; 16];
    id.copy_from_slice(&sha(key)[..16]);
    id
}

impl DurableObject for Hub {
    fn new(state: State, _env: Env) -> Self {
        let sql = state.storage().sql();
        sql.exec("CREATE TABLE IF NOT EXISTS letters(n INTEGER PRIMARY KEY AUTOINCREMENT, whose TEXT, sender TEXT, time INTEGER, body BLOB, UNIQUE(whose, sender))", None)
            .expect("letters");
        Self { room: Rc::new(Room { sql, seats: RefCell::default(), lines: Cell::new(0), open: Cell::new(0) }) }
    }

    async fn fetch(&self, _req: Request) -> Result<Response> {
        if self.room.open.get() >= MAX_PHONES {
            return empty(503);
        }
        let pair = WebSocketPair::new()?;
        pair.server.accept()?;
        let room = self.room.clone();
        room.open.set(room.open.get() + 1);
        wasm_bindgen_futures::spawn_local(async move {
            if let Err(e) = room.line(&pair.server).await {
                console_warn!("line: {e}");
            }
            let _ = pair.server.close(Some(1000), Some(""));
            room.open.set(room.open.get() - 1);
        });
        Response::from_websocket(pair.client)
    }
}

impl Room {
    /// The whole life of a connection.
    async fn line(&self, ws: &WebSocket) -> Result<()> {
        let mut events = ws.events()?;
        let mut raw = [0; 32];
        getrandom::getrandom(&mut raw).map_err(|e| Error::RustError(e.to_string()))?;
        let secret = StaticSecret::from(raw);
        let public = PublicKey::from(&secret);
        let mut hello = [HELLO; 33];
        hello[1..].copy_from_slice(public.as_bytes());
        ws.send_with_bytes(hello)?;

        let mut seat: Option<Rc<Seat>> = None;
        let mut out = Vec::with_capacity(MAX_MESSAGE + 33);
        while let Some(event) = events.next().await {
            let WebsocketEvent::Message(message) = event? else {
                break;
            };
            let Some(data) = message.bytes() else {
                ws.close(Some(1003), Some("binary only"))?;
                break;
            };
            match &seat {
                Some(seat) => self.pass(seat, &data, &mut out)?,
                None => {
                    let Some(key) = proven(&secret, &public, &data) else {
                        ws.close(Some(1008), Some("wrong proof"))?;
                        break;
                    };
                    seat = Some(self.enter(ws, key)?);
                }
            }
        }
        if let Some(seat) = seat {
            let mut seats = self.seats.borrow_mut();
            // a phone that came back already has a new line here
            if seats.get(&seat.id).is_some_and(|s| s.number == seat.number) {
                seats.remove(&seat.id);
            }
        }
        Ok(())
    }

    fn enter(&self, ws: &WebSocket, key: Key) -> Result<Rc<Seat>> {
        let id = id_of(&key);
        self.lines.set(self.lines.get() + 1);
        let seat = Rc::new(Seat { ws: ws.clone(), key, id, number: self.lines.get(), second: Cell::new(0), count: Cell::new(0), bytes: Cell::new(0) });
        ws.send_with_bytes([READY])?;
        self.letters(&seat)?;
        let old = self.seats.borrow_mut().insert(id, seat.clone());
        if let Some(old) = old {
            let _ = old.ws.close(Some(4001), Some("opened again"));
        }
        Ok(seat)
    }

    fn letters(&self, seat: &Seat) -> Result<()> {
        let who = hex(&seat.id);
        let mut any = false;
        let mut out = Vec::new();
        for row in self.sql.exec("SELECT sender, body FROM letters WHERE whose = ? AND time > ? ORDER BY n", vec![who.clone().into(), (now() - KEEP).into()])?.raw() {
            if let [SqlStorageValue::String(sender), SqlStorageValue::Blob(body)] = &row?[..] {
                if let Some(sender) = unhex::<32>(sender) {
                    packet(&mut out, SIGNAL, &sender, body);
                    seat.ws.send_with_bytes(&out)?;
                }
            }
            any = true;
        }
        if any {
            self.sql.exec("DELETE FROM letters WHERE whose = ? OR time < ?", vec![who.into(), (now() - KEEP).into()])?;
        }
        Ok(())
    }

    fn pass(&self, me: &Seat, data: &[u8], out: &mut Vec<u8>) -> Result<()> {
        if data.len() < 17 || data.len() > MAX_MESSAGE || !me.allowed(data.len()) {
            return Ok(());
        }
        let (kind, to, body) = (data[0], &data[1..17], &data[17..]);
        if !matches!(kind, SIGNAL | LETTER | RELAY) {
            return Ok(());
        }
        let mut id: Id = [0; 16];
        id.copy_from_slice(to);
        let friend = self.seats.borrow().get(&id).cloned();
        if let Some(friend) = friend {
            packet(out, if kind == RELAY { RELAY } else { SIGNAL }, &me.key, body);
            if friend.ws.send_with_bytes(&*out).is_ok() {
                return Ok(());
            }
        }
        if kind == LETTER && body.len() <= MAX_LETTER {
            return self.keep(&me.key, &id, body);
        }
        out.clear();
        out.push(ABSENT);
        out.extend_from_slice(to);
        me.ws.send_with_bytes(&*out)
    }

    /// One letter for each pair of phones, the newest.
    fn keep(&self, from: &Key, to: &Id, body: &[u8]) -> Result<()> {
        #[derive(serde::Deserialize)]
        struct Count {
            n: i64,
        }
        let who = hex(to);
        let count: Count = self.sql.exec("SELECT COUNT(*) AS n FROM letters WHERE whose = ?", vec![who.clone().into()])?.one()?;
        if count.n >= MAX_LETTERS {
            return Ok(());
        }
        self.sql.exec(
            "INSERT OR REPLACE INTO letters(whose, sender, time, body) VALUES(?, ?, ?, ?)",
            vec![who.into(), hex(from).into(), now().into(), body.to_vec().into()],
        )?;
        Ok(())
    }
}

impl Seat {
    fn allowed(&self, bytes: usize) -> bool {
        let second = now() as u64 / 1000;
        if self.second.replace(second) != second {
            self.count.set(0);
            self.bytes.set(0);
        }
        self.count.set(self.count.get() + 1);
        self.bytes.set(self.bytes.get() + bytes);
        self.count.get() <= MAX_RATE && self.bytes.get() <= MAX_BYTES
    }
}

/// The phone proves that it owns its key: only then it can have what is addressed to it.
fn proven(secret: &StaticSecret, public: &PublicKey, data: &[u8]) -> Option<Key> {
    if data.len() != 65 || data[0] != HELLO {
        return None;
    }
    let mut key: Key = [0; 32];
    key.copy_from_slice(&data[1..33]);
    let shared = secret.diffie_hellman(&PublicKey::from(key));
    let mut mac = Hmac::<Sha256>::new_from_slice(shared.as_bytes()).expect("any length");
    mac.update(b"resurgence bridge 1");
    mac.update(public.as_bytes());
    mac.update(&key);
    (shared.was_contributory() && mac.verify_slice(&data[33..65]).is_ok()).then_some(key)
}

fn now() -> i64 {
    Date::now().as_millis() as i64
}

fn packet(out: &mut Vec<u8>, kind: u8, from: &Key, body: &[u8]) {
    out.clear();
    out.push(kind);
    out.extend_from_slice(from);
    out.extend_from_slice(body);
}
