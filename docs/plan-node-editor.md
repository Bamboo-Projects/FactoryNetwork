# Plan: Node-Editor im eingebauten Editor

**Stand 08.12.2026: gebaut.** M0 bis M4 sind umgesetzt, Nodes direkt, ohne
CEF, im eingebauten Editor. Text bleibt das Speicherformat. Abweichungen vom
Entwurf stehen in §10.

**Vorgaben von Florian (08.12.):**

- **Alles, was im Code geht, geht auch im Graph.** Der Graph deckt die ganze
  Sprache ab, nicht nur einen Einsteiger-Ausschnitt.
- **Eine Datei darf beliebig groß werden.** Kein Limit an Knoten pro Fläche.

## 1. Ziel

Wer nicht programmiert, soll eine Fabrik bauen können, ohne Manifold zu
tippen: Kästen auf eine Fläche ziehen, Kabel zwischen Anschlüsse legen,
Werte in Felder schreiben. Vorbilder sind die Blueprints der Unreal Engine
und die Flowchart von Steve's Factory Manager, die schon im Spiel lief.

Was gleich bleibt:

- **Laufzeit:** Der Graph erzeugt Manifold-Text, und der läuft durch denselben
  Compiler wie getippter Code. An der Laufzeit ändert sich nichts.
- **Speicherformat:** Gespeichert wird nur der Text. Disketten, Share,
  Projektordner und der CEF-Editor merken nichts vom Graphen.
- **Hin und zurück:** Text und Graph sind zwei Ansichten derselben Datei.
  Wer im Graph etwas ändert und dann in den Text schaut, sieht den Text
  so, wie er ihn verlassen hat, nur mit der Änderung.

## 2. Grundsatz: der Text ist die Wahrheit

Der Graph wird **aus dem AST gebaut** und **nie selbst gespeichert**. Jede
Änderung im Graph wird sofort zu einer Textänderung:

1. Der Graph ändert einen Knoten.
2. Der betroffene Block (eine Deklaration) wird neu gedruckt.
3. Nur dieser Block wird über seinen `Span` im Text ersetzt.
4. Der Text wird neu geparst, der Graph neu aufgebaut.

Damit bleibt alles, was nicht angefasst wurde, Zeichen für Zeichen gleich:
Kommentare, Leerzeilen, Formatierung. Rückgängig machen läuft über dieselbe
Text-Historie wie im Code-Editor, es gibt nur eine.

**Was dafür fehlt:**

- **Ein Drucker** (`ManifoldPrinter`), der aus AST-Knoten Text macht. Den gibt
  es noch nicht.
- **Kommentare im AST.** Der Lexer verwirft sie heute
  (`Lexer.skipBlanksAndComments`). Er muss sie als Beiwerk am nächsten
  Knoten aufheben, sonst verschwindet ein Kommentar, sobald man seinen
  Block im Graph ändert.

## 3. Zwei Ebenen

Die Sprache hat zwei Welten ([sprache.md §2](sprache.md)). Der Graph auch.

### Ebene 1: die Fabrik

Eine Fläche pro Datei. Jede Deklaration ist ein Knoten:

| Text | Knoten |
|---|---|
| `worker` | Worker mit Eingängen **von**, **nach**, Feldern Filter, Menge, Takt |
| `stock` | Vorrat: Item und Menge |
| `group` | Gruppe: Mitglieder als Eingänge, Strategie als Auswahl |
| `recipe` | Rezept: Zutaten links, Ergebnisse rechts, Maschine als Eingang |
| `display` | Anzeige: eine Zeile pro Eintrag |
| `global`, `const` | Wert-Knoten |
| `filter` | Filter-Vorlage |
| `event` | Ereignis-Definition |
| `on`, `fn` | Ein zugeklappter Knoten, Doppelklick öffnet Ebene 2 |

**Geräte sind eigene Knoten.** Die benannten Connectoren des Netzes kommen
aus der `NetworkView` und stehen am Rand. Ein Kabel von „Truhe A“ an den
Eingang **von** eines Workers schreibt `from truhe_a`. Das ist der Teil, der
sich am meisten nach Blueprint anfühlt, und er bildet 1:1 ab.

### Ebene 2: Abläufe in `on` und `fn`

Hier gilt das Blueprint-Muster mit zwei Sorten Kabel:

- **Ablauf-Kabel** (weiß) legen die Reihenfolge der Anweisungen fest.
- **Daten-Kabel** (farbig nach Typ) liefern Werte.

| Text | Knoten |
|---|---|
| `let x = …` / `x = …` | Variable setzen |
| `if … else` | Verzweigung mit Ausgängen **dann** und **sonst** |
| `for x in …` | Schleife mit Ausgängen **je Element** und **fertig** |
| `while` | Schleife mit **solange** und **fertig** |
| `move`, `craft`, `give` … | Aktions-Knoten |
| `await` | Warte-Knoten mit Uhr-Symbol, wie „Delay“ in der Unreal Engine |
| `sleep` | Warte-Knoten mit Dauer |
| `emit` | Ereignis auslösen |
| `return`, `break`, `continue` | End-Knoten |
| Ausdrücke | Reine Knoten ohne Ablauf-Pins (Rechnen, Vergleichen, Abfragen) |

**Kleine Werte stehen im Pin, nicht als eigener Knoten.** `rate 8 per 20t`
ist ein Feld am Worker. Ein Literal oder ein Name als Argument steht als
Eingabefeld direkt am Pin, so wie die Unreal Engine Standardwerte zeigt.
Sonst explodiert ein einfaches `if menge < 64` in fünf Knoten.

### Die eine harte Regel: Abläufe bleiben strukturiert

Manifold kennt kein `goto`. Ein frei verkabelter Ablauf mit Sprüngen kreuz
und quer hätte keinen Text. Deshalb erzwingt der Editor:

- Jeder Ablauf-Ausgang hat **höchstens ein** Ziel.
- Zusammenführen geht nur dort, wo der Text es hat: hinter einer Verzweigung
  oder Schleife läuft der Ablauf automatisch weiter.
- Ein Kabel, das eine Schleife bilden würde, lässt sich nicht ablegen. Der
  Editor zeigt dann „Dafür gibt es die Schleife“.

Das fühlt sich wie Blueprints an, verhindert aber nur, was keinen Text hätte.

## 4. Volle Abdeckung

Jedes Sprachmittel bekommt einen Knoten: jede Deklaration in `Decl`, jede
Anweisung in `Stmt`, jeder Ausdruck in `Expr`, also auch `multiblock`,
`filter`-Vorlagen, Auswahlen mit `except` und Bedingungen, Bereiche,
`await … where … timeout … else`, Lambdas und benannte Argumente.

**Absicherung:** Ein Test geht über alle `Decl`-, `Stmt`- und `Expr`-Arten
(sie sind `sealed`) und schlägt fehl, wenn eine davon keinen Knoten hat. Wer
die Sprache erweitert, kann den Graph so nicht vergessen.

**Code-Knoten** gibt es nur noch für Text, der gerade nicht parst
(`Decl.Invalid`, `Stmt.Invalid`), etwa mitten im Tippen. Er zeigt den
Originaltext und lässt sich als Text bearbeiten. Damit geht beim Umschalten
nie etwas verloren.

## 5. Wo die Knoten stehen

Die Position eines Knotens ist keine Programmlogik, muss aber mitreisen, sonst
sortiert jede Diskette den Graph neu.

**Vorschlag:** ein Kommentarblock am Dateiende.

```
// @layout worker:nachschub 120 40
// @layout stock:0 120 160
// @layout on:redstone_changed 400 40
```

- **Kein neues Format.** Der Lexer überliest Kommentare. Disketten, Share und
  `Project.isValidName` (nur `*.mf`) bleiben unverändert.
- **Reist überall mit**, weil es Teil des Textes ist.
- **Im Text-Editor eingeklappt**, damit es nicht stört.
- **Schlüssel ist der Name**, nicht die Zeile: Wer im Text Zeilen einfügt,
  verschiebt keine Knoten.

Innerhalb von `on`/`fn` werden Positionen nicht gespeichert. Der Ablauf wird
automatisch von oben nach unten angeordnet, Verzweigungen nebeneinander. Das
geht, weil der Ablauf strukturiert ist (§3), und hält den Text frei von
Hunderten Positionszeilen.

Fehlt eine Position, ordnet der Editor den Knoten selbst an.

## 6. Bedienung im Spiel

- **Umschalter** im Code-Reiter und im Vollbild-Editor (`CodeScreen`):
  **Text | Nodes**, auf dieselbe Datei.
- **Fläche:** Ziehen mit rechter oder mittlerer Taste, Zoomen mit dem Mausrad
  in drei festen Stufen. Feste Stufen, weil Minecrafts Schrift bei krummen
  Faktoren unscharf wird.
- **Neuer Knoten:** Kabel ins Leere ziehen oder Rechtsklick. Es öffnet ein
  durchsuchbares Menü (vorhandenes `ContextMenu`), gefiltert nach dem Pin,
  von dem man kam.
- **Items:** aus JEI auf einen Item-Pin ziehen.
- **Geräte:** Liste aus dem Netz, Hineinziehen erzeugt den Geräte-Knoten.
- **Fehler** des Compilers erscheinen am Knoten, weil jeder Knoten seinen
  `Span` kennt.
- **Mitlaufen:** Live-Werte (`LiveValues`) an den Pins und Haltepunkte
  (`ClientBreakpoints`) an Knoten. Das gibt es im Text schon und kostet im
  Graph wenig.
- **Zeichnen:** Kästen und Text wie im Terminal-Stil, Kabel als Bézier-Kurve
  aus kurzen Rechtecken. Was außerhalb der Sicht liegt, wird nicht gezeichnet.

**Für große Dateien:**

- **Übersichtskarte** in einer Ecke, Klick springt hin.
- **Suche** nach Knotennamen, springt zum Treffer.
- **Kommentar-Rahmen** um zusammengehörige Knoten, wie die Comment-Boxen
  in Blueprints. Sie werden als Kommentar im Layout-Block gespeichert.
- **Zuklappen** von `on`/`fn` und Gruppen von Knoten.
- **Nur Sichtbares neu aufbauen:** Nach einer Änderung wird nur der Block
  neu geparst, der sich geändert hat, nicht die ganze Datei.

## 7. Stufen

| # | Inhalt | Aufwand |
|---|---|---|
| M0 | Drucker, Kommentare im AST, Rundreise-Tests über alle Beispiele, Handbuch-Programme und Share-Programme | ~1 Woche |
| M1 | Fläche: Ziehen, Zoomen, Knoten, Kabel, Menü, Übersichtskarte, Suche. Ebene 1 nur ansehen | ~1,5 Wochen |
| M2 | Ebene 1 vollständig bearbeiten, Geräte-Knoten, Layout-Block, Kommentar-Rahmen | ~2 Wochen |
| M3 | Ebene 2 vollständig: alle Anweisungen und Ausdrücke, Abdeckungs-Test | ~2,5 Wochen |
| M4 | Fehler am Knoten, Live-Werte, Haltepunkte, JEI-Ziehen, Handbuch-Seite | ~1 Woche |

Zusammen etwa 8 Wochen. Nach M2 ist es schon für Einsteiger brauchbar,
weil die meisten Fabriken nur aus Ebene-1-Knoten bestehen. Fertig im Sinn
der Vorgabe ist es erst nach M3.

**M0 ist Pflicht vor allem anderen.** Ohne verlustfreie Rundreise wird jede
Änderung im Graph zur Gefahr für den Text. Der Test dafür:
`parse(print(parse(text)))` ergibt denselben AST, und unberührte Blöcke
bleiben byte-gleich.

## 8. Risiken

- **Große Abläufe werden unübersichtlich.** Gegenmittel: `fn` als eigener
  Knoten mit Aufruf-Pins, Zuklappen, und die automatische Anordnung.
- **Zwei gleichzeitig am Entwurf.** Der Graph schreibt in denselben Entwurf
  wie der Text-Editor, also gilt dieselbe Regel wie heute.
- **Schrift beim Zoomen.** Deshalb nur feste Stufen.
- **Erwartung „wie Blueprints“.** Freie Ablauf-Spaghetti gehen nicht (§3).
  Das muss im Handbuch stehen, mit dem Grund.

## 9. Entscheidungen

1. **Layout-Block am Dateiende**, nicht eigene Layout-Datei: kein neues
   Format, reist mit Disketten und Share mit. (Standard gewählt; nicht
   ausdrücklich entschieden.)
2. **Eine Fläche pro Datei, ohne Größenlimit** (Vorgabe 08.12.). Wer
   aufteilen will, nimmt weitere Dateien; der Graph zwingt nicht dazu.

## 10. Wie es gebaut wurde

- **Ablauf von oben nach unten**, nicht von links nach rechts wie in
  Blueprints. Die Anweisungen stehen in der Reihenfolge des Textes, Blöcke
  eingerückt darunter; Rechen-Knoten stehen rechts neben der Zeile, die sie
  füttern. So bleibt der Ablauf auch bei tiefen Verschachtelungen lesbar,
  und Knoten und Blöcke kommen sich nicht in die Quere.
- **Positionen nur auf der Fabrik-Ebene.** Der Ablauf ordnet sich immer
  selbst an, wie geplant.
- **Neue Rechen-Knoten** entstehen durch Tippen oder über das Rechen-Menü
  einer Zeile („… + 1", „storage.count( … )"), nicht durch ein Kabel ins
  Leere. Ein freies Kabel bräuchte eine Stelle im Text, an der es endet;
  die gibt es erst, wenn feststeht, was es wird.
- **Rahmen** stehen wie Positionen im Layout-Block: `// @frame x y b h Titel`.
- **Live-Werte** erscheinen beim Darüberfahren über einem Rechen-Knoten,
  **Haltepunkte** setzt das Menü einer Anweisung; beide sind dieselben wie
  im Text-Editor.
