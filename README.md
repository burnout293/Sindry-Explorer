# Sindry Explorer

Un explorateur de fichiers Android qui réunit le téléphone, le PC, le réseau, l'USB et le cloud
dans la même fenêtre. Usage personnel, sans compte ni publicité, et rien n'est envoyé à personne.

## Ce qu'il fait

| | |
|---|---|
| **Fichiers** | copier, déplacer, renommer, compresser, chercher, récents, corbeille (30 jours par défaut) |
| **Accueil** | outils et raccourcis de dossiers dans l'ordre voulu, en liste ou en grille, avec leurs icônes ; le reste dans « Plus… » |
| **Onglets et vue scindée** | n'importe quel écran dans un onglet, deux à la fois avec une séparation à glisser |
| **Vue façon Windows** | volet, colonnes triables, paysage |
| **Lecteurs** | images, vidéos, musique, PDF, texte avec éditeur, archives, SWF avec [Ruffle](https://ruffle.rs) |
| **Accès PC** | un bureau complet dans le navigateur du PC, avec un code à 6 chiffres qui change toutes les 30 secondes, ou un lecteur réseau pour Windows |
| **Vers un téléphone** | un QR code à scanner, sans rien installer sur l'autre appareil |
| **Réseau** | partages Windows et NAS (SMB), SFTP, FTP et FTPS, WebDAV |
| **USB** | clés et disques FAT32 et exFAT par Android, disques Windows en NTFS en lecture seule par Explorer |
| **Cloud** | Google Drive, OneDrive, Dropbox ; un NAS (Synology, QNAP, Asustor, TrueNAS), Nextcloud, ou tout service WebDAV |
| **Applis** | installer un APK, un APKS ou un XAPK, voir les permissions avant, extraire l'APK d'une appli |
| **Nettoyage** | gros fichiers, doublons au contenu identique, dossiers vides ou sans changement depuis longtemps, APK déjà installés |
| **Tuiles rapides** | Accès PC et envoi par QR, dans le volet d'Android |
| **Sauvegarde** | accueil, raccourcis et préférences dans un fichier, sans compte ni mot de passe |
| **Sindry Core** | si elle est installée : mises à jour, sauvegarde et apparence communes aux applis Sindry |
| **Root** | système en lecture seule par défaut, écriture à activer soi-même |

## Installer

1. Ouvre le fichier `.apk` sur le téléphone.
2. Au premier lancement, Android demande l'**accès à tous les fichiers** : sans lui, un explorateur
   ne voit presque rien.

L'appli n'a ni service d'accessibilité, ni accès aux notifications.

## Ce qui protège tes fichiers

- Une suppression passe par la corbeille. Ce qui n'en a pas (réseau, clé USB) le dit avant.
- Rien n'est écrasé sans te le demander.
- Un déplacement vérifie la copie avant d'effacer l'original.
- Une copie arrêtée ou ratée ne laisse pas de fichier à moitié écrit.
- Une archive piégée ne peut pas écrire hors du dossier choisi.

## Autorisations

| Autorisation | Pour quoi |
|---|---|
| Accès à tous les fichiers | lire et ranger le stockage |
| Installer des applications | ouvrir un APK. Android redemande à chaque fois |
| Installer ses mises à jour sans confirmation | seulement en mode *Automatique*, et pour Explorer seul |
| Voir les applications installées | la page *Applis*, et savoir si un APK sert encore |
| Internet et réseau | Accès PC, réseau, cloud. Aucune statistique, aucune publicité |
| Notifications | suivre et arrêter une copie ou l'Accès PC, savoir qui se connecte |
| Multidiffusion Wi-Fi | répondre au nom `sindry.local` |
| Localisation, « Toujours autoriser » | lire le nom du Wi-Fi, auquel Android la rattache. Demandée seulement si l'allumage automatique est activé ; aucune position n'est lue |
| Batterie sans restriction | allumer l'accès quand l'appli est fermée. Même condition |
| Démarrage avec le téléphone | reprendre l'allumage automatique après un redémarrage |

## Accès PC

Le téléphone et le PC doivent être sur le même Wi-Fi.

- **Code** : 6 chiffres, un nouveau toutes les 30 secondes (TOTP, RFC 6238), affiché dans l'appli et
  dans une appli MFA si on y ajoute la clé. Il ne sert qu'une fois. Cinq erreurs à la suite
  bloquent l'appareil 5 minutes ; dix, jusqu'à ce qu'on le débloque dans *Appareils*. Il est reconnu à
  son adresse IP et à une marque dans son navigateur, car Android cache les adresses MAC.
- **Mot de passe fixe**, en option : demandé en plus du code. Il est aussi la seule clé du lecteur
  réseau de Windows, qui ne sait pas suivre un code.
- **PC connu** : la case « Se souvenir de ce PC » évite de s'identifier pendant 30 jours. Sans
  elle, une session dure 12 heures au plus. *Appareils* montre qui est là, et permet de déconnecter.
- **Fond** : Lagon, Braise, Dunes, ou une photo du téléphone. Les trois dessins viennent de formules,
  dans `outils/fonds.py`.
- **Allumage automatique**, en option : sur les Wi-Fi choisis, et jusqu'à ce qu'on les quitte. Le nom
  d'un Wi-Fi peut s'imiter : le code reste demandé.

Hors des Wi-Fi choisis, l'accès s'éteint seul après 15 minutes sans activité.

### Chiffrement

La page est en **HTTPS** sur `https://sindry.local:8443`, avec un certificat propre à chaque téléphone.
Aucune autorité ne le connaît : le navigateur prévient à la première visite, et l'empreinte affichée
dans l'appli permet de vérifier. Le port 8080 ne fait que renvoyer vers cette adresse. Une option revient
au HTTP, où tout passe en clair. L'envoi par QR vers un autre téléphone reste en HTTP, limité aux
fichiers choisis.

Le **lecteur réseau de Windows** (`\\sindry.local@SSL@8443\dav`) refuse un certificat inconnu : il faut
l'installer une fois par PC, depuis le menu de la page. Windows limite aussi ce lecteur à 50 Mo par
fichier au départ ; la page web n'a pas de limite.

### Envois

Un gros fichier part en morceaux de 4 Mo, chacun avec son empreinte SHA-256. Un morceau abîmé repart
seul, et une coupure du Wi-Fi ne fait rien recommencer. Le fichier enregistré est relu et comparé avant
de prendre son nom. Les dossiers se téléchargent en zip sans compression, plus rapide que le Wi-Fi.

## Cloud

Chaque service exige que l'application soit inscrite chez lui. L'appli guide pas à pas, une seule
fois par service, et l'identifiant obtenu reste sur le téléphone : ce dépôt n'en contient aucun.
Tant qu'un projet Google reste en mode test, Google redemande la connexion chaque semaine.

Pour un NAS ou un autre cloud, il suffit d'une adresse et d'un identifiant : Explorer essaie les accès
habituels de l'appareil, uniquement chiffrés, et s'arrête au premier mot de passe refusé. Nextcloud
s'identifie dans le navigateur et donne à Explorer un mot de passe à part, qui se retire depuis ses réglages.

## Mises à jour

Une fois par jour, l'appli regarde la dernière version publiée dans ce dépôt. *Prévenir* envoie une
notification ; *Automatique* télécharge et installe quand l'appli est fermée, sans copie en cours ni PC
connecté, une fois l'accord « Autoriser cette source » donné à Android ; *Ne rien faire* ne contacte personne. Les données mobiles ne servent que si on le permet. Un
fichier doit venir de ce dépôt, avoir la taille et l'empreinte annoncées, et la signature de la version en place.

## Limites connues

- `Android/data` et `Android/obb` sont fermés par Android à toutes les applis, sauf en root.
- Le NTFS se lit sans s'écrire. Un disque chiffré par BitLocker ne s'ouvre pas.
- Certains SWF anciens ne passent pas dans Ruffle.

## Construire

JDK 17 ou plus récent et SDK Android.

```bash
./gradlew assembleDebug        # essai
./gradlew assembleRelease      # version signée, avec keystore.properties
./gradlew testDebugUnitTest lintDebug
```

Une partie des tests lance de vrais serveurs et de vrais outils (Samba, OpenSSH, ntfs-3g, 7-Zip…)
s'ils sont présents, et passe son tour sinon. La clé de signature n'est jamais dans les sources.

### Publier avec GitHub

Une seule fois : enregistre le secret `SIGNATURE_ZIP` (le fichier de la clé, en base64) dans
*Settings > Secrets and variables > Actions*. Un secret est chiffré et n'est montré à personne ; la clé,
elle, ne va jamais dans les fichiers du dépôt ni dans une version publiée.

Ensuite, à chaque version : onglet *Actions*, *Publier*, *Run workflow*. GitHub teste, signe, contrôle
et publie la version écrite dans `app/build.gradle.kts`, avec le texte de `nouveautes/<version>.md` s'il
existe. Il garde les 3 derniers correctifs, la dernière version de la mineure précédente et celle de la
majeure précédente. Une version déjà publiée n'est jamais remplacée.

## Le code

| Dossier | Rôle |
|---|---|
| `files/` | ce qu'est un lecteur (`Drive.kt`), copie et vérification (`Transfer.kt`), corbeille, archives, nettoyage |
| `net/`, `cloud/`, `usb/` | les autres lecteurs : réseau, services en ligne, disques NTFS |
| `web/` | serveur de l'Accès PC. La page elle-même est dans `assets/web/` |
| `jobs/` | tâches longues, qui continuent quand on quitte l'appli |
| `view/` | lecteurs et éditeur |
| `update/`, `link/` | mises à jour depuis GitHub et lien avec Sindry Core, partagés avec les autres applis Sindry |
| `tiles/` | tuiles des Réglages rapides. Le nom de ces classes ne change plus |
| `ui/` | pages, panneaux et style commun aux applis Sindry |
| `data/`, `system/` | configuration en un seul fichier JSON, stockage, applis, secrets chiffrés |

Composants et licences : [licences.txt](app/src/main/assets/licences.txt), aussi lisible dans
*Réglages*, *À propos*. Icônes [Lucide](licences/Lucide-ISC.txt), police [Archivo](licences/Archivo-OFL.txt).
