# Yomu — lecteur de mangas et webtoons (Android)

Appli Android légère inspirée de Tachiyomi, écrite en Kotlin + Jetpack Compose.
Android 8.0 minimum.

## Installer l'appli

1. Sur ton téléphone, ouvre <https://github.com/Kruikruik/Yomu/releases/latest>.
2. Télécharge **Yomu.apk** et autorise l'installation depuis ton navigateur si Android le demande.

Ensuite, **Plus → Mettre à jour l'appli** installe la dernière version publiée, sans perdre ta bibliothèque.

## Ce que fait l'appli

### Bibliothèque et suivi
- Catégories, statuts de lecture (en cours, à lire, terminé, en pause, abandonné), notes et statistiques.
- Tri, filtres et recherche ; sélection de plusieurs chapitres par appui long.
- Onglets Nouveautés et Historique, reprise à la page où tu t'étais arrêté.
- Vérification automatique des nouveaux chapitres, avec notification (toutes les 12 h par défaut).

### Lecteur
- 3 modes, changeables par série avec ⚙ :
  - **Webtoon** (par défaut) : de haut en bas, avec passage automatique au chapitre suivant ;
  - **Manga** : pages de droite à gauche ;
  - **Pages** : de gauche à droite.
- Touches de volume, défilement automatique, luminosité, marges sur les côtés et recadrage des bords blancs.

### Sources
- **Fichiers du téléphone** : à choisir dans **Plus → Sources → Fichiers locaux**
  (`Dossier / Série / Chapitre`, en dossier d'images ou `.cbz`).
- **Dépôts et extensions Tachiyomi/Mihon** : dans **Plus → Dépôts & Extensions**, ajoute l'adresse
  d'un dépôt (`…/index.pb` ou `…/index.min.json`), puis installe ses extensions (seules celles en anglais sont proposées). Certains dépôts réservent l'accès à Mihon.
- **Extensions JSON** : à écrire ou importer soi-même, voir [docs/extensions.md](docs/extensions.md).
- Navigateur intégré, avec favoris et cookies conservés.

Yomu ne propose que des sources en anglais, et seulement celles que tu installes : rien n'est préinstallé.

### Téléchargements
- Lecture hors-ligne, file d'attente en arrière-plan.
- En option : téléchargement automatique des nouveaux chapitres et suppression après lecture.

### Imports et sauvegardes
- Imports : sauvegarde Tachiyomi/Mihon (`.tachibk`), MyAnimeList (`.xml`), liste Kenmei/CSV,
  liste AniList publique, ou simple liste de titres.
- Les séries introuvables restent dans la liste « À retrouver », avec leur progression.
- Export et restauration à la main, ou sauvegarde automatique chaque jour dans un dossier choisi.

### En cas de problème
**Plus → Diagnostic → Journal des erreurs** permet de copier les erreurs enregistrées.

## Développement

Chaque push sur `main` compile et **publie** l'APK, que l'appli propose ensuite en mise à jour.
Travaille donc sur une autre branche : GitHub y vérifie seulement la compilation, sans rien publier.

La clé de signature (`app/yomu.keystore`) doit rester la même, sinon les mises à jour
ne s'installent plus par-dessus l'appli existante.

Compiler sur ton PC (facultatif, avec JDK 17 et le SDK Android) :

```powershell
.\gradlew.bat assembleRelease
```

L'APK sort dans `app/build/outputs/apk/release/`.

### Ajouter une source intégrée

1. Crée une classe dans `app/src/main/java/com/yomu/reader/source/` qui implémente l'interface `Source`
   (`MangaDexSource.kt` sert d'exemple).
2. Ajoute-la à `online` dans `SourceManager` (`Source.kt`).

Pour un site simple, une extension JSON suffit souvent, sans toucher au code.

### Structure

```
app/src/main/java/
├── com/yomu/reader/
│   ├── MainActivity.kt / YomuApplication.kt   démarrage, cache d'images
│   ├── model/       modèles (série, chapitre)
│   ├── net/         client HTTP, cookies
│   ├── source/      interface Source + sources intégrées
│   ├── extension/   extensions JSON
│   ├── tachi/       dépôts et extensions Tachiyomi/Mihon
│   ├── data/        bibliothèque, téléchargements, imports, sauvegardes, réglages
│   └── ui/          écrans
└── eu/kanade/tachiyomi/, mihon/, tachiyomi/   API reprise de Mihon (Apache 2.0)
```

Les règles pour les IA de code sont dans [AGENTS.md](AGENTS.md).
