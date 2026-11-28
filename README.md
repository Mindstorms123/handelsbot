# Handelsbot

Ein regelbasierter ETF-Bot als Android-App, der **lokal auf dem Handy** läuft und über die offizielle
[Scalable-CLI](https://github.com/ScalableCapital/scalable-cli) echte Kurse abfragt. Er arbeitet als
**Papierhandel**: echte Kurse und Kostenvorschauen, aber nur ein virtuelles Depot.

> **Inoffiziell.** Dieses Projekt steht in keiner Verbindung zu Scalable Capital.
> **Keine Anlageberatung.** Der Code ist ein privates Experiment. Wer damit echtes Geld bewegt, tut das auf eigenes Risiko.

## Was er tut

- **Strategie „Rotation“ (Standard):** hält die ETFs mit dem stärksten Trend der letzten 26 Wochen,
  nur wenn sie über ihrer 40-Wochen-Linie liegen. Gewechselt wird nur, wenn ein anderer ETF mindestens
  5 Prozentpunkte stärker ist. Liegt nichts im Aufwärtstrend, bleibt der Topf in Cash.
  Entscheidung freitags, Stop-Loss −15 %.
- **Strategie „Rücksetzer“ (zum Vergleich):** kauft kurze Rücksetzer (RSI(2) < 10) im Aufwärtstrend.
- **Fester Topf:** Höchstbetrag in der App einstellbar. Der Bot rechnet nur mit seinem eigenen Topf,
  kauft nur ganze Anteile und beachtet die Gebühren (PRIME+: gratis ab 250 €, sonst 0,99 €) sowie den Spread.
- **Sparsam:** kein Dauerbetrieb. Android startet werktags einmal zwischen 17:45 und 18:45 Uhr einen Job
  (WorkManager), der nach rund 10 Sekunden fertig ist. Keine Sprachmodelle, keine Tokens.

## Sicherheit

- Die Anmeldung erfolgt mit `sc login --local-read-only`: Die CLI blockiert damit lokal jede Order.
- Die App ruft Orders nur als **Vorschau** (Phase 1) auf, um Scalables Kostenangabe zu lesen,
  und sendet **nie** `--confirm`.
- Sitzung und Schlüssel liegen im privaten App-Speicher, `allowBackup` ist aus.
- Login per Device-Code im Browser; das Passwort kennt die App nicht. Scalable verlangt spätestens nach
  7 Tagen eine neue Anmeldung, die App erinnert daran.

## Rückblick-Test (2017–2026, 300 €, PRIME+)

| | Endwert | p. a. | max. Verlust | Trades |
|---|---|---|---|---|
| MSCI World einfach halten | 899 € | 12,6 % | −33 % | 0 |
| Rotation | 564 € | 7,1 % | −26 % | 34 |
| Rücksetzer | 290 € | −0,4 % | −19 % | 173 |

Keine Variante schlägt das einfache Halten. Die Rotation hat kleinere Einbrüche, ist aber stark
parameterabhängig. Die Standardwerte sind bewusst Lehrbuchwerte und nicht auf diese Jahre optimiert.
Selbst nachrechnen:

```sh
python3 tools/fetch_history.py          # Tageskurse laden (nach data/, nicht im Repo)
cd android && ./gradlew :engine:run --args=grid
```

## Aufbau

| Pfad | Inhalt |
|---|---|
| `android/engine/` | Handelslogik in reinem Kotlin (Strategie, Gebühren, Rückblick-Test). App und Test nutzen denselben Code. |
| `android/app/` | Android-App (Jetpack Compose): virtuelles Depot, Planung, Benachrichtigungen, Anmeldung. |
| `scalable-cli/` | Scalable-CLI 1.3.0 (Apache-2.0) mit kleinem Android-Patch, siehe unten. |
| `build-sc.sh` | Baut die CLI für `aarch64-linux-android` und legt sie als `libsc.so` in die App. |
| `tools/fetch_history.py` | Lädt historische Tageskurse für den Rückblick-Test. |
| `sc-phone.sh` | Entwicklerhilfe: CLI auf dem angeschlossenen Handy per `adb run-as` ausführen. |

## Bauen

Voraussetzungen: Rust (Toolchain laut `scalable-cli/rust-toolchain.toml`) mit Ziel `aarch64-linux-android`,
Android SDK mit NDK, JDK 17, ein arm64-Gerät mit Android 12 oder neuer.

```sh
rustup target add aarch64-linux-android
ANDROID_HOME=/pfad/zum/sdk ./build-sc.sh
cd android && echo "sdk.dir=/pfad/zum/sdk" > local.properties
./gradlew assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

In der Scalable-Weboberfläche muss unter Profil › Sicherheit › Agentic Investing der CLI-Zugang aktiviert sein.

## Lizenz und Änderungen an der Scalable-CLI

Apache License 2.0, siehe `LICENSE`. Der Ordner `scalable-cli/` ist eine Kopie von
[ScalableCapital/scalable-cli](https://github.com/ScalableCapital/scalable-cli) (Stand `7c41a66`, 10.11.2026).

Geändert wurde nur `scalable-cli/src/transport_security.rs`: Unter Android lädt die CLI den
System-Zertifikatsspeicher des Geräts und prüft per webpki, weil `rustls-platform-verifier` dort eine
JNI-Initialisierung bräuchte, die ein eingebettetes Programm nicht hat. Ein so gebautes Programm ist
**keine offizielle Version** der Scalable-CLI.
