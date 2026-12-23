# Lastmessung: Crafting, Speicherbus, Anzeigen

Stand: 2026-12-23. Fortsetzung von `messung-last-2026-11-03.md`, nur 26.1.2,
dedizierter Entwicklungsserver ohne Client. Gemessen wurden Wege, die in den
früheren Läufen fehlten. Der Messcode war eine Wegwerf-Ergänzung von `fnbench`
und liegt nicht im Repo.

| | vorher | nachher |
|---|--:|--:|
| ein wartender Auftrag, FN max pro Tick (einmal je Sekunde) | 19,9 ms | 1,2–1,5 ms |
| Kiste am Speicherbus ändert sich, danach eine Frage, 5.000 Sorten | 525 µs | 14 µs |
| dasselbe bei 50.000 Sorten | 7,9 ms | 9 µs |
| `byItem()`, 5.000 Sorten aus zwei Items | 133 µs | 0,6 µs |
| `byItem()`, 50.000 Sorten aus zwei Items | 2,3 ms | 0,7 µs |

## Was geändert ist

1. **Der Rezeptindex bleibt.** Er wurde pro Tick neu gebaut, in dem jemand
   fragte, also jede Sekunde pro Controller mit wartendem Auftrag: 9,5 ms bei
   2.396 Werkbankrezepten. Jetzt hängt er an der `RecipeMap` des Spiels
   (`RecipeCache`). Ein `/reload` bringt eine neue. Geprüft auf dem Server: ein
   per Datapack neu geladenes Rezept ist danach bestellbar.
2. **Der Speicherbus trägt nur nach, was sich geändert hat**, statt das
   Verzeichnis zu verwerfen. Dabei behoben: Gab eine Kiste mehr her, als beim
   letzten Lesen darin lag, fehlte die Differenz im Bestand einer zweiten Kiste.
3. **`byItem()` nimmt die vorhandenen Summen je Item.** Anzeigen lösen Namen
   nur noch für die Zeilen auf, die sie zeigen.

## Grenzen

- `byItem()` kostet jetzt nach Items statt nach Sorten. Im Test waren es zwei
  Items; ein Lager mit tausenden verschiedenen Items gewinnt weniger.
- Eine Kiste am Speicherbus wird weiter jeden Tick gelesen: rund 9–15 µs bei
  27 Slots, 300 µs bei 1.000.
- Nicht gemessen: Client, Abläufe, Mehrspieler, ein großes Modpack.
