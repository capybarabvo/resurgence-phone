//! The posts of one Instacraft group: sealed packets in order, and sealed photos. Same requests as the bridge in Java.
//! One of these objects, "public", has the posts of everybody: they are not sealed, and the oldest make room for the new.

use super::*;

const MAX_EVENT: usize = 6_000;
const MAX_EVENTS: i64 = 50_000;
const MAX_PHOTO: usize = 400_000;
const PAGE: usize = 1_000_000;
const MAX_DISK: usize = 2_000_000_000;
/// Of the public posts: events kept, room for the photos, and players who must complain before a post goes away.
const KEEP: i64 = 6_000;
const KEEP_DISK: usize = 1_800_000_000;
const REPORTS: i64 = 3;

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
        sql.exec("CREATE TABLE IF NOT EXISTS feed(n INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT UNIQUE, author TEXT, target TEXT, body BLOB)", None).expect("feed");
        sql.exec("CREATE TABLE IF NOT EXISTS reports(post TEXT, who TEXT, UNIQUE(post, who))", None).expect("reports");
        Self { sql }
    }

    async fn fetch(&self, mut req: Request) -> Result<Response> {
        let path = req.path();
        let owner = req.headers().get("X-Owner")?.unwrap_or_default();
        let body = if req.method() == Method::Post { req.bytes().await? } else { Vec::new() };
        if body.len() > MAX_PHOTO {
            return empty(413);
        }
        let after = req.url()?.query_pairs().find(|(k, _)| k == "after").and_then(|(_, v)| v.parse::<u32>().ok()).unwrap_or(0) as i64;
        if let Some(rest) = path.strip_prefix("/v3/public/") {
            let by = req.headers().get("X-By")?.unwrap_or_default();
            match (req.method(), rest.split_once('/')) {
                (Method::Get, None) => return self.feed(after),
                (Method::Post, None) => return self.post(&by, body),
                (Method::Post, Some(("report", post))) => return self.report(post, by),
                (Method::Post, Some(("photo", _))) => self.room()?,
                (_, Some(("photo", _))) => {}
                _ => return empty(404),
            }
        }
        match (req.method(), path.rsplit_once("/photo/").map(|(_, hash)| hash)) {
            (Method::Get, None) => self.list(after),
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

    // ---- the posts of everybody ----

    /// Number, length and body of each event after this one.
    fn feed(&self, after: i64) -> Result<Response> {
        let mut page = Vec::new();
        for row in self.sql.exec("SELECT n, body FROM feed WHERE n > ? ORDER BY n LIMIT 1000", vec![after.into()])?.raw() {
            if let [n, SqlStorageValue::Blob(body)] = &row?[..] {
                let n = match n {
                    SqlStorageValue::Integer(n) => *n as u32,
                    SqlStorageValue::Float(n) => *n as u32,
                    _ => continue,
                };
                page.extend_from_slice(&n.to_be_bytes());
                page.extend_from_slice(&(body.len() as u32).to_be_bytes());
                page.extend_from_slice(body);
            }
            if page.len() > PAGE {
                break;
            }
        }
        Response::from_bytes(page)
    }

    fn post(&self, by: &str, body: Vec<u8>) -> Result<Response> {
        if body.len() > MAX_EVENT {
            return empty(413);
        }
        let Ok(said) = serde_json::from_slice::<Said>(&body[96..]) else {
            return empty(400);
        };
        if said.id.len() > 40 || !matches!(said.kind.as_str(), "post" | "story" | "like" | "comment" | "follow" | "delete") {
            return empty(400);
        }
        let target = said.target.unwrap_or_default();
        if said.kind == "delete" {
            match self.said(&target)? {
                Some((author, _)) if author == by => self.erase(&target)?,
                Some(_) => return empty(403),
                None => return empty(200),
            }
        }
        self.keep(&said.id, by, &target, body)?;
        empty(200)
    }

    fn keep(&self, id: &str, by: &str, target: &str, body: Vec<u8>) -> Result<()> {
        self.sql.exec("INSERT OR IGNORE INTO feed(id, author, target, body) VALUES(?, ?, ?, ?)", vec![id.into(), by.into(), target.into(), body.into()])?;
        self.sql.exec("DELETE FROM feed WHERE n <= (SELECT MAX(n) FROM feed) - ?", vec![KEEP.into()])?;
        Ok(())
    }

    fn said(&self, id: &str) -> Result<Option<(String, Vec<u8>)>> {
        for row in self.sql.exec("SELECT author, body FROM feed WHERE id = ?", vec![id.into()])?.raw() {
            if let [SqlStorageValue::String(author), SqlStorageValue::Blob(body)] = &mut row?[..] {
                return Ok(Some((std::mem::take(author), std::mem::take(body))));
            }
        }
        Ok(None)
    }

    /// A post, or a comment, with all that was said about it.
    fn erase(&self, id: &str) -> Result<()> {
        self.sql.exec("DELETE FROM feed WHERE id = ? OR target = ?", vec![id.into(), id.into()])?;
        Ok(())
    }

    /// After enough different players complained the post goes away for everybody, with its pictures.
    fn report(&self, post: &str, by: String) -> Result<Response> {
        let Some((_, body)) = self.said(post)? else {
            return empty(200);
        };
        self.sql.exec("INSERT OR IGNORE INTO reports(post, who) VALUES(?, ?)", vec![post.into(), by.into()])?;
        let count: Count = self.sql.exec("SELECT COUNT(*) AS n FROM reports WHERE post = ?", vec![post.into()])?.one()?;
        if count.n < REPORTS || body.len() < 96 || body[..96] == [0; 96] {
            return empty(200);
        }
        if let Ok(said) = serde_json::from_slice::<Said>(&body[96..]) {
            for photo in said.parts.unwrap_or_default().into_iter().chain(said.photo) {
                self.sql.exec("DELETE FROM photos WHERE hash = ?", vec![photo.into()])?;
            }
        }
        self.erase(post)?;
        // no author: only the bridge can say this
        let id = format!("gone-{post}");
        let mut gone = vec![0; 96];
        gone.extend_from_slice(serde_json::to_string(&Gone { kind: "gone", id: &id, target: post })?.as_bytes());
        self.keep(&id, "", post, gone)?;
        empty(200)
    }

    /// The oldest photos leave when the store is nearly full.
    fn room(&self) -> Result<()> {
        for _ in 0..20 {
            if self.sql.database_size() < KEEP_DISK {
                break;
            }
            self.sql.exec("DELETE FROM photos WHERE rowid IN (SELECT rowid FROM photos ORDER BY rowid LIMIT 30)", None)?;
        }
        Ok(())
    }
}

#[derive(serde::Deserialize)]
struct Said {
    kind: String,
    id: String,
    target: Option<String>,
    photo: Option<String>,
    parts: Option<Vec<String>>,
}

#[derive(serde::Serialize)]
struct Gone<'a> {
    kind: &'a str,
    id: &'a str,
    target: &'a str,
}
