//! Who has a phone: one account for each Minecraft account, opened with a code that never comes here.
//! The phone turns the code into two keys: one proves that the code is right, the other seals the "vault", the keys
//! and the friends of the player, that this object keeps without being able to read them.

use super::*;

const MAX_VAULT: usize = 200_000;
const MINUTE: i64 = 60_000;
const DAY: i64 = 24 * 60 * MINUTE;
/// Wrong codes from one address, and from everywhere, before the account closes for a while.
const WRONG: i64 = 5;
const WRONG_ALL: i64 = 100;
/// New accounts from one address in a day.
const MAX_NEW: i64 = 12;
/// Things written on Instacraft in an hour.
const MAX_WRITES: i64 = 400;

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
            return empty(if self.lock(&me.id)?.is_some() { 200 } else { 404 });
        }
        let status = self.open(&me)?;
        if path == "/v3/login" {
            let Ok(login) = serde_json::from_slice::<Login>(&body) else {
                return empty(400);
            };
            if status == 404 {
                return self.register(&me, login);
            }
            if status == 200 && name(&login.name) {
                self.sql.exec("UPDATE people SET name = ?, low = ?, time = ? WHERE id = ?", vec![login.name.clone().into(), login.name.to_lowercase().into(), now().into(), me.id.clone().into()])?;
                return self.vault(&me.id);
            }
        }
        if status != 200 {
            return empty(status);
        }
        match path.as_str() {
            "/v3/vault" => {
                // after a new identity the others must find the new keys
                let (link, sign) = (head("X-Link")?, head("X-Sign")?);
                if unhex::<32>(&link).is_some() && unhex::<32>(&sign).is_some() {
                    self.sql.exec("UPDATE people SET link = ?, sign = ? WHERE id = ?", vec![link.into(), sign.into(), me.id.clone().into()])?;
                }
                self.sql.exec("UPDATE people SET vault = ? WHERE id = ?", vec![body.into(), me.id.into()])?;
                empty(200)
            }
            "/v3/code" if unhex::<32>(&next).is_some() => {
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

    /// 200 when the code is right, 401 when it is not, 404 without an account, 429 after too many attempts.
    fn open(&self, me: &Caller) -> Result<u16> {
        let Some(code) = self.lock(&me.id)? else {
            return Ok(404);
        };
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
            "INSERT INTO people(id, name, low, code, link, sign, vault, time) VALUES(?, ?, ?, ?, ?, ?, NULL, ?)",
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
