# Pixie für Windows

Die PC-Version von Pixie, gebaut mit Kotlin und Compose Multiplatform. Sie benutzt denselben Code wie die Handy-App.

- **Herunterladen:** rechts unter „Releases“ die Datei `Pixie-….exe`.
- **Daten:** `%APPDATA%\Pixie`. API-Schlüssel sind mit dem Windows-Konto verschlüsselt und stehen nie im Code.

## Aufbau
- `src/main/kotlin/app/pixie`: Pixie. Das meiste ist unverändert aus der Handy-App übernommen.
- `src/main/kotlin/app/pixie/pc`: alles, was nur am PC gilt. `PcFeatures` legt fest, was schon geht.
- `src/main/compat`: kleine Ersatzklassen für Android.
- `native`: Rechenteil für KI-Modelle ohne Internet (llama.cpp), gebaut mit `native/bauen-windows.ps1`.

## Bauen
Jede Änderung wird automatisch geprüft. Steht `[windows]` in der Beschreibung einer Änderung, entsteht zusätzlich ein neues Installationsprogramm. Vorher prüft sich das fertige Programm selbst.
