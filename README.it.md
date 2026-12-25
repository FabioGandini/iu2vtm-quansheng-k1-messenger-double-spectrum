<p align="right"><a href="README.md">English</a> · <b>Italiano</b></p>

<p align="center"><img src="images/hero.png" alt="IU2VTM firmware, Quansheng UV-K1 / UV-K5 V3" width="100%"></p>

# IU2VTM · Quansheng UV-K1 / UV-K5 V3

[F4HWN Fusion v8.0.0 di armel](https://github.com/armel/uv-k1-k5v3-firmware-custom) con in più i **messaggi di testo via radio**, un **secondo spettro che scorre le memorie** e uno **schermo che si legge con la radio in mano, senza avvicinarla**.

Dialoga con il firmware gemello per la [UV-K5 V1](https://github.com/FabioGandini/uv-k5-iu2vtm): stesse schermate, stessi tasti, stessi messaggi.

**[⬇ Scarica](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases/latest/download/iu2vtm-k1-display.bin)** · [Cosa c'è in più](#cosa-aggiunge-a-f4hwn) · [Schermate](#schermate) · [Messenger](#messenger) · [Spettro](#spettro) · [Installazione](#installazione)

> [!WARNING]
> Firmware sperimentale: lo usi a tuo rischio. Prima di cominciare salva calibrazione e configurazione della radio. Gran parte delle verifiche è fatta in un simulatore, non su molte radio diverse.

## Cosa aggiunge a F4HWN

Confronto con F4HWN **Fusion v8.0.0**, la versione da cui parte questo firmware.

|  | F4HWN Fusion | IU2VTM |
|:--|:--|:--|
| **Messenger da radio a radio** | – (messaggi APRS, nell'app APRS) | ✅ sempre in ascolto, conferma di consegna |
| **Ping**: chi mi sente e quanto forte | – | ✅ nominativo, dBm, distanza stimata |
| **Cifratura dei messaggi** | – | ✅ ChaCha20, 256 bit |
| **Secondo spettro**, su `F`+`8` | – | ✅ scorre le memorie, per lista |
| **Schermo a doppio VFO** | TINY, CLASSIC | ✅ **LARGE**, CLASSIC |
| **VFO in ricezione** | indicatore lampeggiante | ✅ bianco su nero |
| **Barra del segnale** | solo quadrati pieni | ✅ quadrati pieni e vuoti, stacco dopo S9 |
| **Menu** | per categorie | lista unica |
| **Multiboot, app, APRS, RF Log, VOX, 1750 Hz** | ✅ | ✅ |

<p align="center"><img src="images/before-after.png" width="100%" alt="F4HWN TINY, F4HWN CLASSIC, IU2VTM LARGE"></p>

**A cosa rinunci:** lo stile TINY (al suo posto c'è LARGE), il cambio rapido della luce su `F`+`8`, il profilo audio scritto nella schermata principale. Le frecce scorrono i canali nel verso opposto.

## Schermate

Prese dal firmware stesso, con le proporzioni del display vero (i suoi punti sono più alti che larghi).

<table>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-idle.png" width="270" alt="In attesa"><br><b>In attesa</b><br>Canale, nome e frequenza dei due VFO</td>
<td align="center" valign="top" width="33%"><img src="images/screen-rxA.png" width="270" alt="Riceve su A"><br><b>Riceve su A</b><br>Bianco su nero, S-meter e dBm al centro</td>
<td align="center" valign="top" width="33%"><img src="images/screen-rxB.png" width="270" alt="Riceve su B"><br><b>Riceve su B</b><br>Il tratto sotto il 2: il PTT risponderebbe lì</td>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-after.png" width="270" alt="B ha appena finito"><br><b>B ha appena finito</b><br>Il segno <code>&gt;</code> indica l'ultimo VFO ricevuto</td>
<td align="center" valign="top" width="33%"><img src="images/screen-tx.png" width="270" alt="Trasmette"><br><b>Trasmette</b><br>Frequenza di TX e livello del microfono</td>
<td align="center" valign="top" width="33%"><img src="images/screen-vfo.png" width="270" alt="Modo VFO"><br><b>Modo VFO</b><br>Cifre grandi</td>
</tr>
</table>

### Leggere lo schermo

<p align="center"><img src="images/display-map.png" width="720" alt="Mappa dello schermo"></p>

| N. | Significato |
|:--|:--|
| 1 | Canale, nel **riquadro nero**: VFO principale. `F6` = modo VFO, banda 6 |
| 2 | Modulazione (`CT` / `DC` se c'è un tono), potenza, verso dello shift. Potenza: `1`–`5` = LOW1–LOW5, `M`, `H`; un trattino sopra = potenza User; un lucchetto = TX bloccata |
| 3 | Squelch e passo del VFO principale. In ricezione al loro posto c'è l'S-meter |
| 4 | L'altro VFO |
| 5 | Nome del canale; alla sua destra la lista di scansione, se c'è |
| 6 | Frequenza |
| 7 | Larghezza di banda |
| 8 | CTCSS o DCS del VFO principale |
| 9 | Batteria e stato; `CM`, `C1`–`C4` = banco di configurazione |

## Messenger

<p align="center"><img src="images/k1-k5-link.png" width="100%" alt="UV-K1 ⇄ UV-K5 V1"></p>

Testi brevi tra radio sulla stessa frequenza, senza alcuna rete: AFSK 1200 baud. Li ricevono tutte le radio a portata con `MsgRX` attivo.

<table>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-write.png" width="270" alt="Scrivi"><br><b>Scrivi</b><br>Lettere come sui vecchi cellulari</td>
<td align="center" valign="top" width="33%"><img src="images/screen-chat.png" width="270" alt="Leggi"><br><b>Leggi</b><br><code>&lt;</code> ricevuto · <code>&gt;</code> inviato · <code>+</code> consegnato</td>
<td align="center" valign="top" width="33%"><img src="images/screen-ping.png" width="270" alt="Ping"><br><b>Ping</b><br>Chi risponde, distanza stimata, dBm</td>
</tr>
<tr>
<td align="center" valign="top" width="33%"><img src="images/screen-call.png" width="270" alt="Il tuo nominativo"><br><b>Il tuo nominativo</b><br>Tieni premuto <code>GIÙ</code>, scrivi, <code>MENU</code></td>
<td align="center" valign="top" width="33%"><img src="images/screen-icon.png" width="270" alt="Messaggio da leggere"><br><b>Messaggio da leggere</b><br>La busta in alto, finché non apri il messenger</td>
</tr>
</table>

| Tasto | Nel messenger |
|:--|:--|
| `0`–`9` | scrivi |
| `*` | maiuscole → minuscole → numeri |
| `F` | cancella un carattere; tenuto premuto: cancella tutto |
| `MENU` | invia |
| `SU` / `GIÙ` | scorri i messaggi; `SU` con la riga vuota richiama l'ultimo inviato |
| `SU` tenuto premuto | ping |
| `GIÙ` tenuto premuto | scrivi il tuo nominativo, che resta salvato |
| `EXIT` | esci; mentre scrivi il nominativo: annulla |

- **Per aprirlo:** tieni premuto `MENU`, con la voce di menu `M Long` su `MESSENGER`.
- **Menu:** `MsgRX` ricevi, `MsgACK` manda la conferma di consegna, `MsgEnc` cifra.
- **Lunghezza:** 29 caratteri, compreso il nominativo, che viene messo da solo davanti a ogni messaggio. Restano in memoria gli ultimi 8.
- **Ping senza collisioni:** un numero in fondo al nominativo (`IU*ABC01`, `IU*ABC02`…) dà a ogni radio il suo turno per rispondere.
- **La distanza è solo una stima** ricavata dal segnale: antenne, case e colline la cambiano molto.

> [!IMPORTANT]
> Sulle bande radioamatoriali la cifratura in genere non è ammessa: lì tieni `MsgEnc` spento. Trasmetti solo dove la tua licenza lo consente.

## Spettro

`F`+`8`. Dal modo VFO mostra un pezzo di banda; da un canale scorre **le tue memorie** e mostra il nome di quella attiva.

<table><tr>
<td align="center" width="50%"><img src="images/screen-spec.png" width="380" alt="Banda"><br><b>Banda</b></td>
<td align="center" width="50%"><img src="images/screen-specch.png" width="380" alt="Memorie"><br><b>Memorie</b></td>
</tr></table>

| Tasto | Nello spettro |
|:--|:--|
| `PTT` | esci portando nel VFO il segnale trovato |
| `MENU` | fermati sul picco, sintonia fine |
| `SU` / `GIÙ` | spostati nella banda |
| `1` / `7` | passo |
| `3` / `9` | scala dei livelli |
| `*` / `F` | soglia |
| `4` | banda: quanti passi. Memorie: lista di scansione |
| `5` | banda: scrivi una frequenza |
| `0` / `6` | modulazione / larghezza di banda |
| Tasto laterale 1 | ignora quel segnale |
| `EXIT` | esci |

Fino a 128 canali per scansione. Il bandscope di F4HWN resta su `F`+`5`, il menu delle app su `F`+`7`.

## Installazione

| File | Schermo |
|:--|:--|
| [`iu2vtm-k1-display.bin`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases/latest/download/iu2vtm-k1-display.bin) | **nuovo, caratteri grandi** |
| [`iu2vtm-k1-classic-display.bin`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases/latest/download/iu2vtm-k1-classic-display.bin) | quello precedente, con le stesse funzioni |

Tutte le versioni sono nelle [Releases](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/releases).

1. Salva calibrazione e configurazione con [UV Studio](https://armel.github.io/uvstudio/).
2. Spegni la radio, tieni premuto `PTT` e accendila: è in modalità aggiornamento.
3. In UV Studio scegli *Flash Firmware*, carica il file `.bin` e avvia. Scrive il firmware e i suoi caratteri.
4. Per il nuovo schermo metti `SetGUI` su `LARGE`; per aprire il messenger metti `M Long` su `MESSENGER`.

> [!NOTE]
> Solo per **UV-K1** e **UV-K5 V3**. Per la prima UV-K5 c'è [l'altro firmware](https://github.com/FabioGandini/uv-k5-iu2vtm).

## Codice sorgente

| Ramo | Contenuto |
|:--|:--|
| [`main`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/tree/main) | il firmware di questa pagina |
| [`k1-slim`](https://github.com/FabioGandini/iu2vtm-quansheng-k1-messenger-double-spectrum/tree/k1-slim) | lo stesso con lo schermo precedente |

Per compilarlo: `cmake --preset K1Custom && cmake --build --preset K1Custom`. Tutte le funzioni di F4HWN sono descritte nella [pagina originale](README.F4HWN.md).

## Ringraziamenti

Questo lavoro poggia su quello di altri: [armel F4HWN](https://github.com/armel/uv-k1-k5v3-firmware-custom) e [muzkr](https://github.com/muzkr) (la base di questo firmware), [DualTachyon](https://github.com/DualTachyon/uv-k5-firmware) (primo firmware libero), [OneOfEleven](https://github.com/OneOfEleven), [egzumer](https://github.com/egzumer/uv-k5-firmware-custom), [fagci](https://github.com/fagci) (spettro), [joaquimorg](https://github.com/joaquimorg) e [kamilsss655](https://github.com/kamilsss655/uv-k5-firmware-custom) (messenger, cifratura, spettro delle memorie).

Un grazie particolare a **[Gogu-Qs / GOGUFW](https://github.com/Gogu-Qs/GOGUFW-UV-K1-Messenger)**: il modo in cui il messenger ascolta in sottofondo e aspetta il canale libero si è ispirato al suo lavoro sulla UV-K1, e il suo Messenger e il *Range Check* tra più radio, pubblicati prima, sono stati un riferimento per il ping.

Licenza: [Apache 2.0](LICENSE). Il codice di questo fork è scritto con l'aiuto di Claude (Anthropic).

73 de **IU2VTM**
