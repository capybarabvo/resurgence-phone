//! The posts of one Instacraft group: sealed packets in order, and sealed photos. Same requests as the bridge in Java.

use super::*;

const MAX_EVENT: usize = 6_000;
const MAX_EVENTS: i64 = 50_000;
const MAX_PHOTO: usize = 400_000;
const PAGE: usize = 1_000_000;
const MAX_DISK: usize = 500_000_000;

#[durable_object]
pub struct Space {
    sql: SqlStorage,
}

#[derive(serde::Deserialize)]
struct Count {
    n: i64,
}

impl DurableObject for Space {
    fn new(state: State, _env: Env) -> Self {
        let sql = state.storage().sql();
        sql.exec("CREATE TABLE IF NOT EXISTS events(n INTEGER PRIMARY KEY, hash TEXT UNIQUE, body BLOB)", None).expect("events");
        sql.exec("CREATE TABLE IF NOT EXISTS photos(hash TEXT PRIMARY KEY, owner TEXT, body BLOB)", None).expect("photos");
        Self { sql }
    }

    async fn fetch(&self, mut req: Request) -> Result<Response> {
        let path = req.path();
        let owner = req.headers().get("X-Owner")?.unwrap_or_default();
        let body = if req.method() == Method::Post { req.bytes().await? } else { Vec::new() };
        if body.len() > MAX_PHOTO {
            return empty(413);
        }
        match (req.method(), path.strip_prefix("/v1/photo/")) {
            (Method::Get, None) => {
                let after = req.url()?.query_pairs().find(|(k, _)| k == "after").and_then(|(_, v)| v.parse::<u32>().ok()).unwrap_or(0);
                self.list(after as i64)
            }
            (Method::Post, None) => self.add(body),
            (_, Some(hash)) if unhex::<32>(hash).is_none() => empty(404),
            (Method::Get, Some(hash)) => match self.photo(hash)? {
                Some((_, body)) => Response::from_bytes(body),
                None => empty(404),
            },
            (Method::Post, Some(hash)) => self.save(hash, owner, body),
            (Method::Delete, Some(hash)) => self.delete(hash, owner),
            _ => empty(405),
        }
    }
}

impl Space {
    fn total(&self) -> Result<i64> {
        Ok(self.sql.exec("SELECT COALESCE(MAX(n), 0) AS n FROM events", None)?.one::<Count>()?.n)
    }

    fn list(&self, after: i64) -> Result<Response> {
        let mut page = (self.total()? as u32).to_be_bytes().to_vec();
        for row in self.sql.exec("SELECT body FROM events WHERE n > ? ORDER BY n LIMIT 1000", vec![after.into()])?.raw() {
            if let [SqlStorageValue::Blob(body)] = &row?[..] {
                page.extend_from_slice(&(body.len() as u32).to_be_bytes());
                page.extend_from_slice(body);
            }
            if page.len() > PAGE {
                break;
            }
        }
        Response::from_bytes(page)
    }

    fn add(&self, body: Vec<u8>) -> Result<Response> {
        if body.is_empty() || body.len() > MAX_EVENT {
            return empty(413);
        }
        let hash = hex(&sha(&body));
        let known: Count = self.sql.exec("SELECT COUNT(*) AS n FROM events WHERE hash = ?", vec![hash.clone().into()])?.one()?;
        if known.n > 0 {
            return empty(200);
        }
        let total = self.total()?;
        if total >= MAX_EVENTS || self.sql.database_size() > MAX_DISK {
            return empty(507);
        }
        self.sql.exec("INSERT INTO events(n, hash, body) VALUES(?, ?, ?)", vec![(total + 1).into(), hash.into(), body.into()])?;
        empty(200)
    }

    fn photo(&self, hash: &str) -> Result<Option<(String, Vec<u8>)>> {
        for row in self.sql.exec("SELECT owner, body FROM photos WHERE hash = ?", vec![hash.into()])?.raw() {
            if let [SqlStorageValue::String(owner), SqlStorageValue::Blob(body)] = &mut row?[..] {
                return Ok(Some((std::mem::take(owner), std::mem::take(body))));
            }
        }
        Ok(None)
    }

    /// The owner is the hash of a secret that only the author's phone knows.
    fn save(&self, hash: &str, owner: String, body: Vec<u8>) -> Result<Response> {
        if hex(&sha(&body)) != hash || unhex::<32>(&owner).is_none() {
            return empty(400);
        }
        if self.sql.database_size() > MAX_DISK {
            return empty(507);
        }
        self.sql.exec("INSERT OR IGNORE INTO photos(hash, owner, body) VALUES(?, ?, ?)", vec![hash.into(), owner.into(), body.into()])?;
        empty(200)
    }

    fn delete(&self, hash: &str, owner: String) -> Result<Response> {
        if let Some((keeper, _)) = self.photo(hash)? {
            if hex(&sha(owner.as_bytes())) != keeper {
                return empty(403);
            }
            self.sql.exec("DELETE FROM photos WHERE hash = ?", vec![hash.into()])?;
        }
        empty(200)
    }
}
