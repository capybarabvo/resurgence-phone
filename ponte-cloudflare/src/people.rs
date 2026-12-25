//! Who has a phone: one account for each Minecraft account, opened with a code that never comes here.
//! The phone turns the code into two keys: one proves that the code is right, the other seals the "vault", the keys
//! and the friends of the player, that this object keeps without being able to read them.
//! Some older copies stay too: the administrator can put one back, or free an account whose code was forgotten.

use super::*;

const MAX_VAULT: usize = 200_000;
const MINUTE: i64 = 60_000;
const DAY: i64 = 24 * 60 * MINUTE;
/// Wrong codes from one address, and from everywhere, before the account closes for a while.
const WRONG: i64 = 5;
const WRONG_ALL: i64 = 100;
/// New accounts from one address in a day.
const MAX_NEW: i64 = 12;
/// Older copies of each vault: one a day.
const COPIES: i64 = 10;
/// Hash of the secret of the one who looks after the bridge. The secret itself is only on their computer.
const ADMIN: &str = "58b5d246a5ddc36426c65f933440083a9fbd808638362bff1c2efcff9d0b38d7";
/// Things written on Instacraft in an hour.
const MAX_WRITES: i64 = 400;
/// Questions to the AI in a day: of one player, and of everybody, so that it stays near what Cloudflare gives for free.
const MAX_ASKS: i64 = 40;
const MAX_ASKS_ALL: i64 = 300;

#[durable_object]
pub struct People {
    sql: SqlStorage,
}

#[derive(serde::Deserialize)]
struct Login {
    name: String,
    link: String,
    sign: String,
}

#[derive(serde::Deserialize, serde::Serialize)]
struct Person {
    id: String,
    name: String,
    link: String,
    sign: String,
}

#[derive(serde::Deserialize)]
struct Tries {
    n: i64,
    until: i64,
}

#[derive(serde::Deserialize)]
struct Lock {
    code: String,
}

/// What the administrator sees of an account.
#[derive(serde::Deserialize, serde::Serialize)]
struct Seen {
    id: String,
    name: String,
    time: i64,
    /// Without a code: it was reset, and the player has not chosen another one yet.
    open: i64,
    copies: i64,
}

#[derive(serde::Deserialize, serde::Serialize)]
struct Copy {
    n: i64,
    time: i64,
    size: i64,
    /// Sealed with the code the player has now.
    same: i64,
}

/// What a request says about itself.
struct Caller {
    id: String,
    auth: String,
    /// The address, hashed: enough to count the attempts.
    from: String,
}

impl DurableObject for People {
    fn new(state: State, _env: Env) -> Self {
        let sql = state.storage().sql();
        for table in [
            "CREATE TABLE IF NOT EXISTS people(id TEXT PRIMARY KEY, name TEXT, low TEXT, code TEXT, link TEXT, sign TEXT, vault BLOB, time INTEGER)",
            "CREATE INDEX IF NOT EXISTS people_low ON people(low)",
            "CREATE TABLE IF NOT EXISTS tries(what TEXT PRIMARY KEY, n INTEGER, until INTEGER)",
            "CREATE TABLE IF NOT EXISTS old(n INTEGER PRIMARY KEY AUTOINCREMENT, id TEXT, code TEXT, vault BLOB, time INTEGER)",
            "CREATE INDEX IF NOT EXISTS old_id ON old(id)",
        ] {
            sql.exec(table, None).expect("people");
        }
        Self { sql }
    }

    async fn fetch(&self, mut req: Request) -> Result<Response> {
        let path = req.path();
        let headers = req.headers().clone();
        let head = |name: &str| -> Result<String> { Ok(headers.get(name)?.unwrap_or_default()) };
        let from = hex(&sha(head("CF-Connecting-IP")?.as_bytes())[..12]);
        let me = Caller { id: head("X-Id")?, auth: head("X-Auth")?, from };
        if !uuid(&me.id) {
            return empty(400);
        }
        let next = head("X-Next")?;
        let body = if req.method() == Method::Post { req.bytes().await? } else { Vec::new() };
        if body.len() > MAX_VAULT {
            return empty(413);
        }
        // only says if the account exists: the phone asks for its code or for a new one
        if path == "/v3/account" {
            return empty(self.lock(&me.id)?.map_or(404, |code| if code.is_empty() { 410 } else { 200 }));
        }
        if let Some(what) = path.strip_prefix("/v3/admin/") {
            let secret = head("X-Admin")?;
            return if hex(&sha(secret.as_bytes())) == ADMIN { self.admin(what, &req) } else { empty(404) };
        }
        let status = self.open(&me)?;
        if path == "/v3/login" {
            let Ok(login) = serde_json::from_slice::<Login>(&body) else {
                return empty(400);
            };
            if status == 404 || status == 410 {
                return self.register(&me, login);
            }
            if status == 200 && name(&login.name) {
                self.sql.exec("UPDATE people SET name = ?, low = ?, time = ? WHERE id = ?", vec![login.name.clone().into(), login.name.to_lowercase().into(), now().into(), me.id.clone().into()])?;
                let mut answer = self.vault(&me.id)?;
                let back = format!("b:{}", me.id);
                if self.tries(&back)?.n > 0 {
                    answer.headers_mut().set("X-Back", "1")?;
                    self.sql.exec("DELETE FROM tries WHERE what = ?", vec![back.into()])?;
                }
                return Ok(answer);
            }
        }
        if status != 200 {
            return empty(status);
        }
        // an older copy was put back: the phone must take it before it writes over it
        if (path == "/v3/vault" || path == "/v3/code") && self.tries(&format!("b:{}", me.id))?.n > 0 {
            return empty(409);
        }
        match path.as_str() {
            "/v3/vault" => {
                // after a new identity the others must find the new keys
                let (link, sign) = (head("X-Link")?, head("X-Sign")?);
                if unhex::<32>(&link).is_some() && unhex::<32>(&sign).is_some() {
                    self.sql.exec("UPDATE people SET link = ?, sign = ? WHERE id = ?", vec![link.into(), sign.into(), me.id.clone().into()])?;
                }
                self.copy(&me.id, DAY)?;
                self.trim(&me.id)?;
                self.sql.exec("UPDATE people SET vault = ? WHERE id = ?", vec![body.into(), me.id.into()])?;
                empty(200)
            }
            "/v3/code" if unhex::<32>(&next).is_some() => {
                self.copy(&me.id, 0)?;
                self.sql.exec("UPDATE people SET code = ?, vault = ? WHERE id = ?", vec![check(&me.id, &next).into(), body.into(), me.id.into()])?;
                empty(200)
            }
            "/v3/find" => {
                let look = req.url()?.query_pairs().find(|(k, _)| k == "name").map(|(_, v)| v.to_lowercase()).unwrap_or_default();
                if !name(&look) || look.len() < 2 {
                    return Response::from_json(&Vec::<Person>::new());
                }
                // everything that starts with it: "{" comes after all the letters of a name
                let found: Vec<Person> = self
                    .sql
                    .exec("SELECT id, name, link, sign FROM people WHERE low >= ? AND low < ? AND id != ? ORDER BY low LIMIT 12", vec![look.clone().into(), format!("{look}{{").into(), me.id.into()])?
                    .to_array()?;
                Response::from_json(&found)
            }
            // asked by the worker before a question goes to the AI
            "/v3/asks" => {
                if self.count(&format!("q:{}", me.id), DAY)? > MAX_ASKS {
                    return empty(429);
                }
                empty(if self.count("asks", DAY)? > MAX_ASKS_ALL { 503 } else { 200 })
            }
            // asked by the worker before something is written on Instacraft
            "/v3/check" => {
                if self.count(&format!("w:{}", me.id), 60 * MINUTE)? > MAX_WRITES {
                    return empty(429);
                }
                let found: Vec<Person> = self.sql.exec("SELECT id, name, link, sign FROM people WHERE id = ?", vec![me.id.into()])?.to_array()?;
                Response::from_json(&found[0])
            }
            _ => empty(404),
        }
    }
}

impl People {
    fn lock(&self, id: &str) -> Result<Option<String>> {
        Ok(self.sql.exec("SELECT code FROM people WHERE id = ?", vec![id.into()])?.to_array::<Lock>()?.pop().map(|l| l.code))
    }

    fn tries(&self, what: &str) -> Result<Tries> {
        Ok(self.sql.exec("SELECT n, until FROM tries WHERE what = ?", vec![what.into()])?.to_array::<Tries>()?.pop().unwrap_or(Tries { n: 0, until: 0 }))
    }

    fn set(&self, what: &str, n: i64, until: i64) -> Result<()> {
        self.sql.exec("INSERT OR REPLACE INTO tries(what, n, until) VALUES(?, ?, ?)", vec![what.into(), n.into(), until.into()])?;
        Ok(())
    }

    /// One more in this stretch of time.
    fn count(&self, what: &str, stretch: i64) -> Result<i64> {
        let old = self.tries(what)?;
        let (n, until) = if old.until > now() { (old.n + 1, old.until) } else { (1, now() + stretch) };
        self.set(what, n, until)?;
        Ok(n)
    }

    /// Puts the vault among the older copies, if the last one is older than this.
    fn copy(&self, id: &str, age: i64) -> Result<()> {
        self.sql.exec(
            "INSERT INTO old(id, code, vault, time) SELECT id, code, vault, ? FROM people WHERE id = ? AND length(vault) > 0 AND NOT EXISTS (SELECT 1 FROM old WHERE id = people.id AND time > ?)",
            vec![now().into(), id.into(), (now() - age).into()],
        )?;
        Ok(())
    }

    fn trim(&self, id: &str) -> Result<()> {
        self.sql.exec("DELETE FROM old WHERE id = ? AND n NOT IN (SELECT n FROM old WHERE id = ? ORDER BY n DESC LIMIT ?)", vec![id.into(), id.into(), COPIES.into()])?;
        Ok(())
    }

    /// For the one who looks after the bridge: to give back to a player what was lost. The vaults stay sealed also here.
    fn admin(&self, what: &str, req: &Request) -> Result<Response> {
        let asked: std::collections::HashMap<String, String> = req.url()?.query_pairs().into_owned().collect();
        let get = |k: &str| asked.get(k).cloned().unwrap_or_default();
        let id = get("id");
        match what {
            "list" => {
                let look = get("name").to_lowercase();
                if !look.is_empty() && !name(&look) {
                    return empty(400);
                }
                let all: Vec<Seen> = self
                    .sql
                    .exec(
                        "SELECT id, name, time, code = '' AS open, (SELECT COUNT(*) FROM old WHERE old.id = people.id) AS copies FROM people WHERE instr(low, ?) > 0 ORDER BY time DESC LIMIT 40",
                        vec![look.into()],
                    )?
                    .to_array()?;
                return Response::from_json(&all);
            }
            "copies" => {
                let all: Vec<Copy> = self
                    .sql
                    .exec("SELECT old.n, old.time, length(old.vault) AS size, old.code = people.code AS same FROM old JOIN people ON people.id = old.id WHERE old.id = ? ORDER BY old.n DESC", vec![id.into()])?
                    .to_array()?;
                return Response::from_json(&all);
            }
            _ => {}
        }
        if self.lock(&id)?.is_none() {
            return empty(404);
        }
        match what {
            // with the code of that time: the copy opens only with that one
            "back" => {
                let n = get("n").parse::<i64>().unwrap_or(0);
                let there: Vec<Lock> = self.sql.exec("SELECT code FROM old WHERE n = ? AND id = ?", vec![n.into(), id.clone().into()])?.to_array()?;
                let Some(code) = there.into_iter().next() else {
                    return empty(404);
                };
                self.copy(&id, 0)?; // what is there now stays among the copies
                self.sql.exec("UPDATE people SET code = ?, vault = (SELECT vault FROM old WHERE n = ?) WHERE id = ?", vec![code.code.into(), n.into(), id.clone().into()])?;
                self.set(&format!("b:{id}"), 1, 0)?;
            }
            // the player chooses another code; the friends on their computer stay, the copy goes among the old ones
            "reset" => {
                self.copy(&id, 0)?;
                self.sql.exec("UPDATE people SET code = '', vault = NULL WHERE id = ?", vec![id.clone().into()])?;
                self.sql.exec("DELETE FROM tries WHERE what = ?", vec![format!("b:{id}").into()])?;
            }
            "unlock" => {}
            _ => return empty(404),
        }
        self.trim(&id)?;
        // whoever was shut out can try again
        self.sql.exec("DELETE FROM tries WHERE what = ? OR substr(what, 1, 39) = ?", vec![format!("g:{id}").into(), format!("a:{id}:").into()])?;
        empty(200)
    }

    /// 200 when the code is right, 401 when it is not, 404 without an account, 410 when the code was reset, 429 after too many attempts.
    fn open(&self, me: &Caller) -> Result<u16> {
        let Some(code) = self.lock(&me.id)? else {
            return Ok(404);
        };
        if code.is_empty() {
            return Ok(410);
        }
        let (here, all, good) = (format!("a:{}:{}", me.id, me.from), format!("g:{}", me.id), format!("k:{}:{}", me.id, me.from));
        let (h, a) = (self.tries(&here)?, self.tries(&all)?);
        // where the right code was given once, the attempts of strangers do not shut the owner out
        if h.until > now() && h.n >= WRONG || a.until > now() && a.n >= WRONG_ALL && self.tries(&good)?.n == 0 {
            return Ok(429);
        }
        if check(&me.id, &me.auth) != code {
            self.count(&here, 15 * MINUTE)?;
            self.count(&all, DAY)?;
            return Ok(401);
        }
        if h.n > 0 {
            self.sql.exec("DELETE FROM tries WHERE what = ?", vec![here.into()])?;
        }
        if self.tries(&good)?.n == 0 {
            self.set(&good, 1, 0)?;
        }
        Ok(200)
    }

    fn register(&self, me: &Caller, login: Login) -> Result<Response> {
        if !name(&login.name) || [&me.auth, &login.link, &login.sign].iter().any(|k| unhex::<32>(k).is_none()) {
            return empty(400);
        }
        if self.count(&format!("n:{}", me.from), DAY)? > MAX_NEW {
            return empty(429);
        }
        self.sql.exec(
            "INSERT OR REPLACE INTO people(id, name, low, code, link, sign, vault, time) VALUES(?, ?, ?, ?, ?, ?, NULL, ?)",
            vec![me.id.clone().into(), login.name.clone().into(), login.name.to_lowercase().into(), check(&me.id, &me.auth).into(), login.link.into(), login.sign.into(), now().into()],
        )?;
        self.set(&format!("k:{}:{}", me.id, me.from), 1, 0)?;
        empty(201)
    }

    fn vault(&self, id: &str) -> Result<Response> {
        for row in self.sql.exec("SELECT vault FROM people WHERE id = ?", vec![id.into()])?.raw() {
            if let [SqlStorageValue::Blob(vault)] = &mut row?[..] {
                return Response::from_bytes(std::mem::take(vault));
            }
        }
        empty(200)
    }
}

fn check(id: &str, auth: &str) -> String {
    hex(&sha(format!("{id}:{auth}").as_bytes()))
}

fn name(s: &str) -> bool {
    (1..=16).contains(&s.len()) && s.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_')
}

fn uuid(s: &str) -> bool {
    s.len() == 36 && s.bytes().all(|c| c.is_ascii_digit() || (b'a'..=b'f').contains(&c) || c == b'-')
}
