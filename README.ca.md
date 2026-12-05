<p align="center">
  <img src="docs/images/banner.png" alt="WebCar2" width="720" />
</p>

<h1 align="center">WebCar2</h1>

<p align="center">
  <a href="README.ca.md"><b>Català</b></a> · <a href="README.md">English</a><br/>
  📥 <a href="install.ca.md"><b>Guia d'instal·lació</b></a> — obtingueu l'APK a qualsevol capçalera Android Auto, sense botiga
</p>

**WebCar2** és un navegador Android Auto natiu que converteix la pantalla de bord del
cotxe en un navegador web complet i un llançador d'aplicacions per als moments en què el
cotxe està aparcat. Combina un navegador WebView estilo telèfon amb una interfície real
d'Android Auto (Car App Library), reconeixement de veu i síntesi de voz, un lobby de
marcapàgines amb targetes reordenables arrossegant, compartició per codi QR, un selector
de plugins de la suite WebCar, una configuració guiada de permisos i un sistema totalment
automatitzat d'auto-actualització.

Està construït sobre [AABrowser de Kododake](https://github.com/kododake/AABrowser) i
l'amplia amb l'ecosistema WebCar: descobriment dinàmic de plugins, guia de permisos i
auto-actualització des d'un servidor d'llançaments propi.

> [!NOTE]
> **Requereix Android 15 o posterior** (minSdk 35) al telèfon que projecta a una capçalera
> Android Auto, o una unitat nativa Android Automotive.

---

## Instal·lació

Descarregueu un APK signat de l'[última versió](../../releases) i instal·leu-lo al telèfon
o a la unitat Android Automotive. No cal Google Play. Les instruccions pas a pas
(activar fonts desconegudes als ajustos de desenvolupador d'Android Auto, triar l'APK
correcte, sideloading, actualitzacions i solució de problemes) són a
[install.ca.md](install.ca.md) — disponibles en [Català](install.ca.md) i
[English](install.md).

## Donneu suport al projecte

WebCar2 és lliure, de codi obert i sense anuncis. Si us agrada i voleu suportar el
desenvolupament, podeu invitar l'autor a un cafè:

[![PayPal](https://img.shields.io/badge/PayPal-donate-00457C?style=for-the-badge&logo=paypal)](https://paypal.me/elricdog)
[![GitHub Sponsors](https://img.shields.io/badge/GitHub%20Sponsors-sponsor-EA4AA8?style=for-the-badge&logo=githubsponsors)](https://github.com/sponsors/elricdog)

## 1. Resum de funcions

| | |
|---|---|
| Lobby | Primera pantalla amb una graella de marcapàgines (icona emoji + etiqueta), reordenació arrossegant amb pulsació llarga de 3 segons, i accés directe al navegador |
| Navegador | WebView complet amb UI Material 3, barra d'adreces amb cerca, enrere/endavant/recarrega, vídeo a pantalla completa, mode escriptori i perfils d'user-agent per lloc (Chrome / Safari, mòbil / escriptori) |
| Android Auto | Sessió Car App Library amb llista de marcapàgines a la pantalla del cotxe, WebView renderitzada a la superfície AA i dos modes d'entrada: tacte clàssic o cursor trackpad amb velocitats ajustables |
| Veu | Pont de reconeixement de veu i TTS amb focus d'àudio correcte, utilitzable per les pàgines web a través de la suite de plugins WebCar |
| Marcapàgines | Gestor complet: afegir/renomar/esborrar, selector d'icones emoji amb paleta curada, modes UA i mode vídeo per marcapàgina, exportació/importació JSON |
| QR | Genera un codi QR de la URL actual per obrir-la en un altre dispositiu; també accepta URL i text compartits d'altres apps |
| Selector de plugins | Descubriment d'un toc de la suite de plugins WebCar des del catàleg oficial d'aquest repo (`plugins/plugins.json`): cada plugin nou publicat al servidor i al catàleg apareix a l'app automàticament — ràdio, jocs (Tetris, Arkanoid), assistent IA, preus de gasolina, temps i més |
| Guia de permisos | Llista de targetes en la primera execució que comprova cada permís (micròfon, ubicació, càmera, notificacions, dibuixar sobre apps, Android Auto) i obre la pantalla exacta del sistema per concedir-lo, amb resum d'estat i insígnia 🔐 al lobby |
| Auto-actualització | Un cop al dia en iniciar (i a demanda des del menú), l'app consulta les GitHub Releases per veure si hi ha una versió més nova, descarrega l'APK corresponent (variant debug o release) amb el DownloadManager del sistema i obre l'instal·lador automàticament; l'usuari només confirma |
| Trackpad remot | Una activity dedicada que converteix la pantalla del telèfon en control remot de la pantalla del cotxe |
| Analítica | Comptatges d'ús anònims i opcionals via una instància pròpia d'Umami; sense dades personals, sense rastjadors de tercers |

## 2. Stack tecnològic

| | |
|---|---|
| Llenguatge | Kotlin |
| UI | Views + Material Design 3 (DynamicColors) |
| Integració amb el cotxe | AndroidX Car App Library 1.7 (plantilles, superfície del cotxe, context del cotxe) |
| Web | Android WebView + Android WebKit (peticions de permisos, geolocalització) |
| Veu | Ponts SpeechRecognizer + TextToSpeech exposats al JS via `@JavascriptInterface` |
| QR | ZXing |
| Build | Gradle (Kotlin DSL) + catàleg de versions, minSdk 35 / compileSdk 36 |

## 3. Compilar l'aplicació

Requisits:

- JDK 17 o posterior
- SDK d'Android amb platform 36 i build tools 36.x

```
echo "sdk.dir=/camí/Android/Sdk" > local.properties

./gradlew assembleDebug        # compila l'APK de debug
./gradlew assembleRelease      # compila l'APK de release
./gradlew installDebug         # instal·la en un dispositiu connectat
```

L'aplicació no requereix claus d'API. `local.properties` és l'única configuració local.

### Signatura de releases

Les compilacions de release es signen automàticament quan hi ha les propietats de signatura
disponibles (`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
`RELEASE_KEY_PASSWORD` via `gradle.properties`, `local.properties` o variables d'entorn);
sense elles, els APK de release s'usen amb la clau de debug i s'imprimeix un avís. Els
keystores i fitxers de contrasenyes són gitignored i mai s'han de cometre. Guardeu una
còpia de seguretat segura del keystore de release: sense ell és impossible publicar
actualitzacions que substituïscuin una versió ja instal·lada.

## 4. Auto-actualització

El canal oficial d'actualitzacions és les **GitHub Releases** d'aquest repositori. Un cop
al dia en iniciar (i a demanda des del menú), l'app consulta l'API de GitHub Releases per
l'última tag `vX.Y.Z`, busca l'actiu que correspon a la variant instal·lada
(`AABrowser-X.Y.Z.apk` per release, `AABrowser-X.Y.Z_debug.apk` per debug), el descarrega
amb el DownloadManager del sistema i obre l'instal·lador automàticament en completar-se.
L'usuari només confirma. Les comprovacions es limiten a un cop al dia; el menú té un
botó «Comprovar actualitzacions ara» que evita la limitació. Es pot ometre una versió i
no es tornarà a oferir.

## 5. Plugins WebCar

L'app pot afegir com a marcapàgines plugins web complementaris (ràdio, jocs, assistent
IA, gasolineres, temps, notícies…). Tous els plugins són HTML/JS purs servits des de
**GitHub Pages** a `https://elricdog.github.io/WebCar2/plugins/`, i el **catàleg** de
plugins viu en aquest repositori a [`plugins/plugins.json`](plugins/plugins.json).

A l'app, **Marcapàgines → 🧩 Afegir plugin WebCar** consulta el catàleg i afegeix
qualsevol plugin com a marcapàgina amb un toc. Per publicar un plugin nou: deixeu un
fitxer `.html` a la carpeta `plugins/` i afegiu una entrada a `plugins/plugins.json` —
no cal actualitzar l'app.

Els plugins amb IA (Ask, Tasks, Quiz, resums de Notícies, generació d'imatges de Paint)
no tenen backend: cadascun mostra un botó 🤖 que obre un diàleg de configuració on
l'usuari introdueix el seu propi motor d'IA — qualsevol endpoint OpenAI-compatible
(URL + clau + model) o una clau d'API de Google Gemini. La configuració es desa només
al dispositiu. Sense motor configurat, les funcions no d'IA de cada plugin segueixen
funcionant i les funcions d'IA mostren un missatge explicatiu.

## 6. Permisos

| Permís | Per què |
|---|---|
| INTERNET | Navegar, llista de plugins, auto-actualització |
| RECORD_AUDIO | Reconeixement de veu per comandes i pàgines |
| MODIFY_AUDIO_SETTINGS | Focus d'àudio per TTS i multimèdia |
| POST_NOTIFICATIONS | Notificacions de descàrregues i actualitzacions |
| ACCESS_FINE_LOCATION / ACCESS_COARSE_LOCATION | Geolocalització sol·licitada per pàgines web |
| CAMERA | Pàgines que usen la càmera (QR, video trucades) |
| READ_MEDIA_IMAGES / READ_MEDIA_VIDEO |Selectors de multimèdia a les pàgines |
| SYSTEM_ALERT_WINDOW | Opcional: cursor superposat per al mode trackpad AA |
| REQUEST_INSTALL_PACKAGES | Obrir l'instal·lador per actualitzacions confirmades |

La guia de permisos dins l'app (primera execució, o menú → 🔐 Permisos) obre la pantalla
exacta del sistema per a cadascun.

## 7. Llicència i atribució

Aquesta aplicació és programari lliure: la podeu redistribuir i/o modificar sota els
termes de la GNU General Public License, versió 3.

WebCar2 és un treball derivat de [AABrowser](https://github.com/kododake/AABrowser) de
Kododake. El copyright original pertany als autors d'AABrowser; les addicions de WebCar2
(guia de permisos, selector de plugins, auto-actualització, lobby, integració de jocs)
són copyright © 2026 Oriol Ribell Bachs (elricdog). Si feu servir aquest codi, si us
plau manteniu l'atribució a tots dos repositoris.