# Resurgence Phone

Uno smartphone per **Minecraft 1.21.11 e 26.2 (Fabric)**, solo lato client: il server di gioco non deve installare nulla e non riceve niente.

- Chiamate, videochiamate e messaggi tra amici, anche di gruppo e su server diversi; in chiamata si può silenziare ogni persona; GIF nei messaggi; gli amici vicini vedono lo schermo del telefono in mano, tranne le cose private
- Amici da cercare per nome Minecraft o con un codice senza indirizzo IP, con richiesta da accettare
- Un codice (PIN, password o parola) protegge il telefono di ogni account; i dati restano cambiando modpack
- Telefono nella mano sinistra mentre si gioca e mentre Minecraft carica, in verticale o in orizzontale (tasto H), foto, selfie e video
- Instacraft pubblico, YouTube nel telefono (CrafTube), Spotify in sottofondo (CrafTunes), browser (Craftware), AI che risponde per iscritto e a voce, notifiche in alto nello schermo
- Giochi con classifiche tra contatti e duelli: Minecart Surfers, scacchi, tris, forza 4, blackjack, snake e altri

Istruzioni complete: [consegna/LEGGIMI.md](consegna/LEGGIMI.md)

## Compilare

Serve un JDK 25 per Gradle; il percorso è in `gradle.properties` (`org.gradle.java.home`), da adattare al proprio PC.

```
./gradlew build              # Minecraft 1.21.11
cd 26.2 && ./gradlew build   # Minecraft 26.2
```

La mod esce in `build/libs`. Per giocare servono Fabric API e Java 21 (1.21.11) o Java 25 (26.2).

La versione 26.2 usa lo stesso codice: `26.2/build.gradle` lo copia, cambia i nomi del gioco che sono diversi e tiene in `26.2/src` solo i file da riscrivere.

## Cartelle

- `src/client`: la mod
- `26.2`: la stessa mod per Minecraft 26.2
- `ponte-cloudflare`: il ponte in Rust per Cloudflare Workers (richieste, riserva per le chiamate, Instacraft)
- `src/ponte`: il vecchio ponte di Instacraft, da tenere su un PC
- `src/testmod`: comandi per provare la mod in gioco, non inclusi nel jar

## Ponte

Servono Node, Rust con il target `wasm32-unknown-unknown` e `worker-build`.

```
cd ponte-cloudflare
npm install
npx wrangler dev --port 8787   # sul proprio PC
node test/hub.mjs              # lo controlla
node test/people.mjs           # account e Instacraft pubblico, solo sul proprio PC
npx wrangler deploy            # lo mette online
```

L'indirizzo pubblico va in `Bridge.HOME`.

## Pubblicare una versione

I telefoni leggono `update.json` e i jar dal ponte. Dopo aver messo i due jar in `consegna` e scritto le novità in `consegna/novita.json`:

```
cd ponte-cloudflare
node release.mjs               # firma e prepara public/
npx wrangler deploy
node release.mjs check https://resurgence-phone.resurgence-phone-ponte.workers.dev
```

La chiave per firmare è `.resurgence-phone/update.key` nella cartella dell'utente, fuori dal repository. Va tenuta segreta e copiata in un posto sicuro: senza, i telefoni non accettano più versioni nuove.
