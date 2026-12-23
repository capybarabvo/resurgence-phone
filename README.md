# Resurgence Phone

Uno smartphone per **Minecraft 1.21.11 (Fabric)**, solo lato client: il server di gioco non deve installare nulla e non riceve niente.

- Chiamate, videochiamate e messaggi tra amici, anche di gruppo e su server diversi
- Codici amico senza indirizzo IP, con richiesta da accettare
- Telefono nella mano sinistra mentre si gioca, foto, selfie e video
- Instacraft, notifiche in alto nello schermo
- Giochi con classifiche tra contatti e duelli: Minecart Surfers, scacchi, tris, forza 4, blackjack, snake e altri

Istruzioni complete: [consegna/LEGGIMI.md](consegna/LEGGIMI.md)

## Compilare

Serve un JDK 25 per Gradle; il percorso è in `gradle.properties` (`org.gradle.java.home`), da adattare al proprio PC.

```
./gradlew build
```

La mod esce in `build/libs`. Per giocare servono Java 21 e Fabric API.

## Cartelle

- `src/client`: la mod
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
npx wrangler deploy            # lo mette online
```

L'indirizzo pubblico va in `Bridge.HOME`.
