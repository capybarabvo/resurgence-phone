# Resurgence Phone 3.2 · Minecraft 1.21.11 Fabric

## Installare il telefono
Metti in `mods`:
- `resurgence-phone-3.2.0.jar`
- Fabric API per 1.21.11

Se avevi **Echofono**, togli il suo jar: è la stessa mod con il nome nuovo. Identità, amici, messaggi e foto passano da soli nella cartella `resurgence-phone`; quella vecchia, `echofono`, resta com'era. I codici amico già scambiati restano validi.

Serve solo a chi usa il telefono. Il server Minecraft non deve installare nulla e non riceve chiamate, messaggi, foto, voce o partite. Il telefono usa la lingua impostata nel gioco.

- **K** apre il telefono, **J** lo mette via o lo mostra durante una chiamata.
- Le notifiche escono in alto nello schermo per 5 secondi. Con **K** apri direttamente quella che vedi.
- Quando ti chiamano, **K** risponde e **J** rifiuta. Se è una videochiamata rispondi con la fotocamera accesa.
- Per girarti col telefono aperto **tieni premuto il tasto destro** e muovi il mouse. Va bene anche il sinistro, sull'immagine della fotocamera o fuori dal telefono.
- Un clic destro senza muovere il mouse torna indietro.

## Aggiungere un amico (chiamate, video, voce, messaggi)
1. Nel telefono apri **Aggiungi**, aspetta "Pronto" e premi **Copia il codice**.
2. Mandalo in privato al tuo amico, per esempio su Discord. Lui fa lo stesso con te.
3. Ognuno copia il codice dell'altro e preme **Incolla il codice**.

Dovete farlo **entrambi**, con il gioco aperto. Poi il telefono si ricollega da solo.

- Il codice contiene il tuo indirizzo IP: dallo solo a chi ti fidi.
- Per scoprire quell'indirizzo il telefono interroga i server STUN pubblici di Cloudflare e Google.
- Se un amico resta "non in linea" anche se gioca, l'IP di uno dei due è cambiato: scambiatevi di nuovo i codici.
- Con alcuni router o reti (hotspot del telefono, scuole) il collegamento diretto può non riuscire.
- I messaggi scritti a un amico scollegato partono quando siete di nuovo collegati.

## Giochi
| Gioco | Come si gioca | Classifica |
|---|---|---|
| Block Boom | trascina i pezzi sulla griglia, oppure clicca il pezzo e poi la casella | punti |
| Snake | WASD o frecce | mele (quella d'oro vale 3) |
| Tetro | A/D muovi, W gira, S scendi, Spazio lascia, C tieni | punti |
| Fusione | WASD, frecce o trascina: unisci due minerali uguali | punti |
| Minecart Surfers | A/D cambi binario, W o Spazio salti, S rotoli, oppure trascini col mouse | metri, più 2 per ogni smeraldo |
| Vola Pollo | Spazio o clic | tronchi superati |
| Riflessi | clicca quando diventa verde | media di 5 prove |
| Blackjack | fiches finte, senza valore | massimo raggiunto |
| Scacchi, Tris, Forza 4 | contro il telefono (3 livelli) o contro un amico | vittorie, sconfitte e patte |

- Snake, Tetro, Vola Pollo e Minecart Surfers si fermano da soli se chiudi il telefono. **P** mette in pausa.
- **Sfidare un amico**: apri Scacchi, Tris o Forza 4 e premi **Sfida** accanto al suo nome. Gli arriva una notifica; può accettare o rifiutare.
- Non serve essere in linea insieme per tutta la partita: sfide e mosse in attesa partono appena siete di nuovo collegati.
- Ogni telefono controlla le mosse dell'altro e scarta quelle non valide. I punteggi delle classifiche invece sono quelli dichiarati dal telefono dell'amico.
- In Minecart Surfers corri con la tua skin. La calamita attira gli smeraldi e il totem ti salva da uno scontro. Se tocchi il fianco di un treno arriva il creeper: un altro errore entro 5 secondi e hai perso.
- Per sfide e classifiche dovete avere **entrambi** almeno la 3.0, per la classifica di Minecart Surfers la 3.1. Con chi ha la 2.x funzionano solo chiamate e messaggi.

## Interfaccia
- L'app **BatixVen** apre il canale YouTube nel browser.
- La home ha due pagine: rotella del mouse, trascinamento o clic sui puntini.
- Clicca la barra in alto per le notifiche e gli interruttori rapidi, la linea in basso per tornare alla home.
- In **Impostazioni** scegli tema chiaro o scuro, sfondo e colore. Come sfondo va bene anche una tua foto.
- In **Chiamate** c'è un tastierino: scrivi il nome di un amico coi tasti, come sui vecchi telefoni.

## Instacraft (facoltativo)
Serve un ponte acceso, gestito da uno di voi. Se è spento, tutto il resto del telefono funziona; in Instacraft si vedono i post già caricati e quelli nuovi partono quando il ponte torna.

### Chi gestisce il ponte
1. Su un PC o un servizio online con Java 21 avvia:

   ```
   java -jar instacraft-ponte.jar
   ```

2. Il programma scrive un link `http://INDIRIZZO:8490/#...`. Metti l'indirizzo del ponte al posto di `INDIRIZZO`. Su un PC di casa è il tuo IP pubblico, e devi aprire la porta TCP 8490 sul router.
3. Copia il link, apri **Instacraft** nel telefono e premi **Incolla invito o link**.
4. Tocca l'icona del profilo, premi **Copia invito** e manda l'invito agli amici.

Il link del ponte serve una volta sola e solo a te: agli amici manda l'**invito**.

### Gli amici
Copia l'invito ricevuto, apri **Instacraft** e premi **Incolla invito o link**.

### Da sapere
- Post, commenti e foto sono cifrati: il ponte non può leggerli. Vede però gli IP di chi si collega e quanti dati passano.
- Chi ha l'invito può leggere e pubblicare. Non si può togliere una singola persona: per farlo serve un gruppo nuovo.
- I dati stanno nella cartella `ponte-dati`, accanto al programma. Non cancellarla. Alcuni servizi online gratuiti la svuotano a ogni riavvio.
- Porta diversa: `java -jar instacraft-ponte.jar 9000`.

## Segreti (non leggere se vuoi scoprirli da solo)
Sono otto, e il conto si vede in fondo alle Impostazioni.

<details><summary>Mostra le soluzioni</summary>

1. Premi sette volte la versione nelle Impostazioni: sblocca lo sfondo Sculk del primo telefono.
2. Chiama 2733737 (CREEPER).
3. Chiama 3426663 (DIAMOND).
4. Chiama 437627463 (HEROBRINE) o 666.
5. Chiama 118.
6. Nella home premi ↑ ↑ ↓ ↓ ← → ← → B A.
7. Scrivi in chat "auguri", "buon natale", "diamanti" o "gg".
8. Arriva a 15 in Vola Pollo.

Con tutti e otto sblocchi il colore Oro.
</details>
