# Resurgence Phone

Uno smartphone per **Minecraft 1.21.11 (Fabric)**, solo lato client: il server di gioco non deve installare nulla e non riceve niente.

- Chiamate, videochiamate e messaggi diretti tra amici, anche su server diversi
- Fotocamera con selfie, album, notifiche in alto nello schermo
- Instacraft, tramite un piccolo ponte da ospitare a parte; il resto funziona anche senza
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
- `src/ponte`: il ponte di Instacraft
- `src/testmod`: comandi per provare la mod in gioco, non inclusi nel jar
