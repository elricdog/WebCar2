# Instal·lar el WebCar2

[Català](install.ca.md) · [English](install.md)

## Requisits

- Android 15 o posterior (API 35+) al telèfon, **o** una unitat nativa Android Automotive
- Una capçalera Android Auto (o l'app Android Auto al telèfon) per veure la pantalla del cotxe

## 1. Obtenir l'APK

Descarregueu l'últim APK signat de la [pàgina de releases](../../releases):

- `AABrowser-X.Y.Z.apk` — compilació release (petita, minificada, recomanada)
- `AABrowser-X.Y.Z_debug.apk` — compilació debug (més gran, per a proves)

## 2. Activar fonts desconegudes (Android Auto)

Per executar l'app a la pantalla del cotxe cal desbloquear un cop els Ajustos de
Desenvolupador ocults d'Android Auto:

1. **Obriu els ajustos d'Android Auto** al telèfon (cerqueu "Android Auto" a Ajustos)
2. **Desbloquegeu el mode desenvolupador:** baixeu fins al final i **toqueu 10 vegades
   la secció "Versió"**. Toqueu **OK** al pop-up
3. **Obriu els Ajustos de desenvolupador:** toqueu el **menú de tres punts (⋮)** a la
   part superior dreta → **Ajustos de desenvolupador**
4. **Activeu Fonts desconegudes:** activeu la casella **Unknown sources**

## 3. Instal·lar

Copieu l'APK al telèfon (o descarregueu-hi) i obriu-lo. Permeteu que el sistema instal·li
des de aquesta font si ho demana ("Instal·lar apps desconegudes" → permetre al gestor
d'arxius o navegador). A Android 8+ aquest permís és per app i es demana un cop.

Alternativament, amb [adb](https://developer.android.com/tools/adb):

```
adb install AABrowser-X.Y.Z.apk
```

## 4. Primera execució

En el primer inici l'app ofereix una **guia de permisos**: una llista de targetes
(micròfon, ubicació, càmera, notificacions, dibuixar sobre apps, Android Auto) que obre
la pantalla exacta del sistema per concedir cadascuna. Es recomana concedir el micròfon i
la ubicació per a la suite de plugins WebCar (comandes de veu, gasolineres, temps).

## 5. Actualitzacions

L'app comprova actualitzacions automàticament un cop al dia, o a demanda des del menú
(☰ → 🔄 Comprovar actualitzacions ara). Quan troba una versió més nova la descarrega i
obre l'instal·lador; només cal que confirmeu.

## Solució de problemes

**L'app no s'obre a la pantalla del cotxe?**
Si l'app no s'obre a Android Auto, proveu d'obrir primer una app de navegació que no
sigui Google Maps (com **Waze**) i després obriu el WebCar2.

**L'app no apareix a Android Auto?**
Comproveu que Unknown sources estigui actiu (pas 2) i que Android Auto s'hagi reiniciat
(reconnecteu el telèfon o reinicieu la capçalera).

**Avís d'"Instal·lació blocada" o de "Play Protect"?**
És normal en apps sideloaded. Trieu "Instal·la igualment" / "Instal·la sense escanejar".