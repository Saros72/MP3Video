# MP3Video

**English** · [Česky](#česky)

Android app that turns an audio file (MP3 and other formats) and a cover image into an MP4 video with an animated audio visualization. Made for uploading music to YouTube and similar services.

## Screenshots

<p>
  <img src="screenshots/Screenshot_1.jpg" width="32%" alt="Main screen">
  <img src="screenshots/Screenshot_2.jpg" width="32%" alt="Rendering">
  <img src="screenshots/Screenshot_3.jpg" width="32%" alt="Done">
</p>
<p>
  <img src="screenshots/Screenshot_4.jpg" width="32%" alt="Result video with wave visualization">
  <img src="screenshots/Screenshot_5.jpg" width="32%" alt="FFmpeg CLI">
  <img src="screenshots/Screenshot_6.jpg" width="32%" alt="FFmpeg CLI log">
</p>

## Features

- Video from an audio file and a cover image: the cover is taken from the audio tags, or you pick your own; without a cover a card with the song title is generated
- Visualizations: Wave, Spectrum, Mirror, or none (cover only)
- Resolution 480p or 720p
- Gradient of 1 to 6 colors with a color picker (including hex input)
- Hardware H.264 encoding (MediaCodec) through FFmpegKit, so it is fast and light on the battery
- Rendering runs in a foreground service with a progress notification, so it continues when the screen is locked or you leave the app
- The finished video is saved to `Movies/Mp3Video`
- Hidden **FFmpeg CLI** screen (menu, or long press on the title) for running your own FFmpeg commands in a folder you choose
- No ads, no accounts, no internet access; everything is processed on the device

## Requirements

Android 10 (API 29) or newer, 64-bit ARM (arm64-v8a).

## Usage

1. Pick an audio file.
2. Optionally pick a cover image (long press the button to go back to the automatic cover).
3. Choose the visualization, resolution and colors.
4. Tap **Start**. When it is done, the video is saved and can be played straight from the app.

> Some phones (for example Xiaomi/HyperOS) pause heavy apps in the background when another app is opened. If that happens, keep MP3Video open or return to it; rendering then continues where it stopped.

## Build

The project has no Gradle wrapper. The APK is built by GitHub Actions (`.github/workflows/build.yml`, run it manually from the Actions tab): JDK 17, Gradle 8.11.1, Android Gradle Plugin 8.9.1.

Locally: `gradle :app:assembleDebug`

## Privacy

The app does not collect, store or send any personal data and has no network access. See the [privacy policy](PRIVACY.md).

## Licenses

Video is encoded with [FFmpeg](https://ffmpeg.org) through FFmpegKit, using the LGPL build (`ffmpeg-kit-full`). FFmpeg is licensed under the LGPL v3. See the About window in the app for details.

## Author

Petr Sárka

---

## Česky

Android aplikace, která z audio souboru (MP3 i dalších formátů) a obrázku udělá MP4 video s animovanou vizualizací zvuku. Vznikla pro nahrávání hudby na YouTube a podobné služby.

### Funkce

- Video z audio souboru a obrázku: cover se vezme z tagů v souboru, nebo si vybereš vlastní; když žádný není, vytvoří se karta s názvem písně
- Vizualizace: Vlna, Spektrum, Zrcadlo, nebo žádná (jen cover)
- Rozlišení 480p nebo 720p
- Barevný přechod z 1 až 6 barev s výběrem barvy (i zadáním hex kódu)
- Hardwarové kódování H.264 (MediaCodec) přes FFmpegKit, takže je rychlé a šetří baterii
- Renderování běží ve službě na popředí s notifikací o průběhu, takže pokračuje i při zamčené obrazovce nebo po odchodu z aplikace
- Hotové video se uloží do `Movies/Mp3Video`
- Skrytá obrazovka **FFmpeg CLI** (menu, nebo dlouhý stisk na nadpisu) pro vlastní příkazy FFmpeg ve složce, kterou si vybereš
- Žádné reklamy, žádné účty, žádný přístup k internetu; vše se zpracovává v zařízení

### Požadavky

Android 10 (API 29) a novější, 64bitový ARM (arm64-v8a).

### Použití

1. Vyber audio soubor.
2. Volitelně vyber obrázek (dlouhým stiskem tlačítka se vrátíš k automatickému coveru).
3. Zvol vizualizaci, rozlišení a barvy.
4. Klepni na **Spustit**. Po dokončení se video uloží a lze ho přehrát přímo z aplikace.

> Některé telefony (například Xiaomi/HyperOS) při otevření jiné aplikace pozastaví náročné aplikace na pozadí. Pokud se to stane, nech MP3Video otevřené nebo se do něj vrať, renderování pak pokračuje tam, kde skončilo.

### Sestavení

Projekt nemá Gradle wrapper. APK se sestavuje v GitHub Actions (`.github/workflows/build.yml`, spouští se ručně v záložce Actions): JDK 17, Gradle 8.11.1, Android Gradle Plugin 8.9.1.

Lokálně: `gradle :app:assembleDebug`

### Soukromí

Aplikace neshromažďuje, neukládá ani neodesílá žádné osobní údaje a nemá přístup k síti. Viz [zásady ochrany soukromí](PRIVACY.md).

### Licence

Video se kóduje pomocí [FFmpegu](https://ffmpeg.org) přes FFmpegKit, v LGPL variantě (`ffmpeg-kit-full`). FFmpeg je licencován pod LGPL v3. Podrobnosti jsou v okně O aplikaci.

### Autor

Petr Sárka
