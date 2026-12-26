# Sindry Explorer

Un explorateur de fichiers Android qui réunit le téléphone, le PC, le réseau, l'USB et le cloud
dans la même fenêtre. Usage personnel, sans compte ni publicité, et rien n'est envoyé à personne.

## Ce qu'il fait

| | |
|---|---|
| **Fichiers** | copier, déplacer, renommer, compresser, chercher, récents, favoris, corbeille (30 jours par défaut) |
| **Vue façon Windows** | volet, colonnes triables, onglets, double panneau, paysage |
| **Lecteurs** | images, vidéos, musique, PDF, texte avec éditeur, archives, SWF avec [Ruffle](https://ruffle.rs) |
| **Accès PC** | un bureau complet dans le navigateur du PC, avec un code neuf à chaque démarrage, ou un lecteur réseau WebDAV |
| **Vers un téléphone** | un QR code à scanner, sans rien installer sur l'autre appareil |
| **Réseau** | partages Windows et NAS (SMB), SFTP, FTP et FTPS, WebDAV |
| **USB** | clés et disques FAT32 et exFAT par Android, disques Windows en NTFS en lecture seule par Explorer |
| **Cloud** | Google Drive, OneDrive, Dropbox, avec tes propres identifiants |
| **Applis** | installer un APK, un APKS ou un XAPK, voir les permissions avant, extraire l'APK d'une appli |
| **Nettoyage** | gros fichiers, doublons au contenu identique, dossiers vides, APK déjà installés |
| **Tuiles rapides** | Accès PC, envoyer par QR, chercher, téléchargements, nettoyage, dans le volet d'Android |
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
| Voir les applications installées | la page *Applis*, et savoir si un APK sert encore |
| Internet et réseau | Accès PC, réseau, cloud. Aucune statistique, aucune publicité |
| Notifications | suivre et arrêter une copie ou l'Accès PC |

## Accès PC

Le téléphone et le PC doivent être sur le même Wi-Fi. Le code change à chaque démarrage, cinq
erreurs bloquent l'entrée un moment, et l'accès s'éteint seul après 15 minutes sans activité.

La page passe en `http`, donc **sans chiffrement** : à garder pour un réseau de confiance, pas pour
le Wi-Fi d'un hôtel.

## Cloud

Chaque service exige que l'application soit inscrite chez lui. L'appli guide pas à pas, une seule
fois par service, et l'identifiant obtenu reste sur le téléphone : ce dépôt n'en contient aucun.
Tant qu'un projet Google reste en mode test, Google redemande la connexion chaque semaine.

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

## Le code

| Dossier | Rôle |
|---|---|
| `files/` | ce qu'est un lecteur (`Drive.kt`), copie et vérification (`Transfer.kt`), corbeille, archives, nettoyage |
| `net/`, `cloud/`, `usb/` | les autres lecteurs : réseau, services en ligne, disques NTFS |
| `web/` | serveur de l'Accès PC. La page elle-même est dans `assets/web/` |
| `jobs/` | tâches longues, qui continuent quand on quitte l'appli |
| `view/` | lecteurs et éditeur |
| `tiles/` | tuiles des Réglages rapides. Le nom de ces classes ne change plus |
| `ui/` | pages, panneaux et style commun aux applis Sindry |
| `data/`, `system/` | configuration en un seul fichier JSON, stockage, applis, secrets chiffrés |

Composants et licences : [licences.txt](app/src/main/assets/licences.txt), aussi lisible dans
*Réglages*. Icônes [Lucide](licences/Lucide-ISC.txt), police [Archivo](licences/Archivo-OFL.txt).
