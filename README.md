# RemAssist

Android-app (OnePlus 15, Android 12+) die met de hoofdcamera de voorligger volgt, zijn afstand, snelheid en vertraging schat en waarschuwt als je moet remmen. Alles gebeurt op het toestel, zonder internet.

**Dit is een hulpmiddel, geen remsysteem.** De app kan voertuigen missen, te laat waarschuwen of vals alarm geven. Ze ziet geen fietsers, voetgangers of obstakels, en kan lichten, borden, treinen en voorrang van rechts missen.

## Installeren

### Met Android Studio
1. Open deze map in Android Studio en wacht tot de synchronisatie klaar is.
2. Zet op de OnePlus USB-foutopsporing aan (Instellingen > Info > 7× op buildnummer tikken, daarna Ontwikkelaarsopties).
3. Sluit het toestel aan en druk op Run.

### Zonder Android Studio
Zet de map in een GitHub-repository. De workflow *APK bouwen* maakt bij elke push een APK; je vindt ze bij Actions > de laatste run > Artifacts.

## Eerste gebruik
1. Bevestig het toestel stevig in een houder, staand (portret), met vrij zicht door een proper stuk voorruit en zonder jouw zicht te hinderen. Zet het scherm zo recht mogelijk rechtop.
2. Zet het **alarmvolume** hoog. Bij het starten hoor je twee pieptonen als controle.
3. **Richtpunt:** gaat vanzelf. De hoogte van de horizon volgt uit de helling van het toestel; links-rechts leert de app tijdens de eerste kilometers achter een voorligger op rechte wegen (boven 36 km/u). Het kruisje hoort op de horizon te staan. Klopt dat niet, sta dan stil op een rechte weg en hou je vinger op het punt waar de weg aan de horizon verdwijnt. In Instellingen zet je het terug op automatisch.
4. **Afstand ijken:** parkeer achter een gewone wagen op een gemeten afstand (bv. 15 m) en verschuif in Instellingen de afstandscorrectie tot het cijfer klopt.
5. Rij eerst enkele ritten met een passagier die meekijkt, vóór je op de meldingen let.

## Meldingen
| Melding | Wanneer |
|---|---|
| HOU AFSTAND (enkel beeld) | langer dan 2 s minder dan 1 s volgafstand, boven 30 km/u |
| LET OP (2 tonen) | je zou na je reactietijd harder dan 4 m/s² moeten remmen, of botsing binnen 2,6 s |
| REM! (snelle tonen, rood scherm) | harder dan 6 m/s², of botsing binnen 1,6 s |

Onder 15 km/u zwijgt de app. Vroeg/Normaal/Laat rekent met 1,7 / 1,2 / 0,8 s reactietijd.

## Rijweg
Het groene vlak is wat de app als rijweg ziet, de twee witte lijnen zijn de baan die ze voor jou verwacht, ook in de bocht die nog moet komen. Voertuigen voorbij de rand van de rijweg tellen niet mee, behalve als ze echt recht voor je staan. Ziet de app de weg niet goed, dan valt ze terug op de huidige bocht (gyroscoop).

## Lichten en voorrang
Linksboven verschijnt een pictogram met de geschatte afstand.

| Pictogram | Wanneer |
|---|---|
| Rood of oranje licht | een verkeerslicht bij jouw baan staat op rood of oranje; groen wordt niet getoond |
| Overweg | een overwegkruis komt eraan; "OVERWEG DICHT" als de rode lichten om beurt knipperen |
| Stopbord (B5) | tot je er voorbij bent |
| Voorrang van rechts (B17) | tot 40 m na het bord |

Per soort kies je in Instellingen: uit, tonen, of tonen met geluid. Bij rood klinkt het geluid pas als je merkbaar moet remmen; dan staat er ook ROOD LICHT.

Opgelet:
- **Voorrang van rechts zonder bord ziet de app niet.** Dat zijn de meeste kruispunten waar de regel geldt.
- Geen pictogram betekent dus nooit dat je kan doorrijden. Zeker aan een overweg: kijk en luister zelf.
- Pijllichten en lichten van een andere strook kunnen door elkaar gehaald worden.
- Het model voor B17 en overwegen is getraind op nagetekende borden, nog niet getest op echte Belgische.

## Snelheidsborden
Rechtsonder staat het bord met de snelheidslimiet die nu geldt, met daaronder waarom (bebouwde kom, autosnelweg, woonerf, fietsstraat). Het blijft staan zolang het van toepassing is. Je eigen snelheid kleurt oranje als je er meer dan 3 km/u boven zit.

| Bord | Wat de app doet |
|---|---|
| C43 (snelheid) | geldt tot het volgende kruispunt; vervalt als je afslaat |
| C45, C46 (einde) | terug naar de zone of de algemene limiet |
| Zonebord en einde zone | geldt tot het bord "einde zone", ook na afslaan |
| F1, F3 (bebouwde kom, einde) | 50 (Brussel 30), daarna de algemene limiet van het gewest |
| F5, F7 (autosnelweg) en F9, F11 (autoweg) | 120, of de algemene limiet van het gewest |
| F12a, F12b (woonerf) | 20 |
| F111, F113 (fietsstraat) | 30 |

Een kruispunt waar je rechtdoor rijdt, ziet de app niet. Daarom krijgt een C43 een **vraagteken** als er een tijd geen herhaling kwam (400 m in de bebouwde kom, 1,2 km erbuiten, 4 km op de autosnelweg). Later vervalt hij.

Opgelet:
- De app kent geen onderborden (enkel vrachtwagens, bepaalde uren) en geen borden met alleen een plaatsnaam.
- Een bord voor een afrit of zijstraat kan per vergissing meetellen, en een gemist bord blijft gemist. **De borden langs de weg beslissen altijd.**
- Stel je gewest in bij Instellingen.
- Vanaf 1 juni 2027 geldt de nieuwe Code van de openbare weg: controleer dan de regels en borden.

Getraind op nagemaakte borden, BelgiumTS en GTSRB. Die datasets zijn voor onderzoek gemaakt: controleer hun licentie als je de app ooit verspreidt.

## Nummerplaat
Boven het kader van de voorligger verschijnt zijn nummerplaat, tot op ongeveer 15 m en als ze scherp in beeld is. Een plaat verschijnt pas na twee gelijke lezingen. Ze wordt nergens bewaard, ook niet in de ritgegevens, en verdwijnt zodra de voorligger verandert. Uitzetten kan in Instellingen.

## Hoe het werkt
- `core/YoloxDecoder` YOLOX-tiny (Apache-2.0) vindt auto's, vrachtwagens, bussen en motoren, 15×/s.
- Datzelfde model heeft een eigen extra uitgang voor het wegdek, getraind op COCO (annotaties CC BY 4.0). `core/Road` haalt daar de wegranden, bochten en het richtpunt uit.
- `PriorityReader` en `core/Priority` vinden stopborden, B17, overwegen en de kleur van verkeerslichten.
- `Model` en `Npu` laten de drie zwaarste modellen op de NPU van de OnePlus 15 rekenen (ONNX Runtime QNN, Hexagon V81, 16-bits). De app start op de processor en schakelt pas over als de NPU op een echt beeld hetzelfde uitkomt. Lukt dat niet, dan blijft de processor rekenen. Rechts boven de cijfers staat wie rekent; uitzetten kan in Instellingen. De APK bevat daarvoor software van Qualcomm met een eigen licentie.
- `core/RangeFilter` afstand = brandpuntsafstand × voertuigbreedte / kaderbreedte, met een Kalmanfilter voor snelheid en vertraging. De tijd tot botsing hangt niet af van de aangenomen breedte.
- `core/LeadTracker` kiest de voorligger in de eigen baan, met de gyroscoop voor bochten.
- `SignReader` en `core/SpeedLimit` vinden en lezen de borden en bepalen de geldende limiet.
- `PlateReader` en `core/Plate` zoeken en lezen de nummerplaat (modellen van ankandrew, MIT).
- `core/EgoMotion` eigen snelheid uit gps en versnellingsmeter.
- `core/CollisionWarning` alle drempels.

`./gradlew testDebugUnitTest` draait de simulaties.

## Ritgegevens
CSV per rit in `Android/data/be.tomtech.remassist/files/ritten` (laatste 20). Geen beelden, geen locatie. Handig om drempels bij te stellen. `ms_beeld` en `ms_borden` zeggen hoe lang het rekenwerk duurt.

## Beperkingen
- Onder 7 beelden/s staat er "Te traag": dan reageert de app te laat. Laat het toestel afkoelen en zet energiebesparing uit.
- Werkt enkel zolang de app op het scherm staat, dus niet naast een navigatie-app.
- Voorbij ongeveer 60 m, en bij hard remmende voorliggers op de autosnelweg, komt een waarschuwing vaak te laat om volledig te stoppen.
- Bestelwagens en vrachtwagens hebben uiteenlopende breedtes: de afstand kan daar 10 tot 20 % afwijken.
