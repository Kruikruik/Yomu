# Yomu — lecteur de mangas et webtoons (Android)

Appli Android minimaliste et légère inspirée de Tachiyomi, écrite en Kotlin + Jetpack Compose.
Android 8.0 minimum.

## Installer l'appli

1. Sur ton téléphone, ouvre <https://github.com/Kruikruik/Yomu/releases/latest>.
2. Télécharge **Yomu.apk** et autorise l'installation depuis ton navigateur si Android le demande.

Ensuite, **Réglages → Mettre à jour l'appli** installe la dernière version publiée, sans perdre ta bibliothèque.

## Ce que fait l'appli

- **Biblio** : tes séries suivies, recherche rapide, tri (dernière lecture, non lus, titre, date d'ajout), filtre non lus, actualisation à la demande et reprise en 1 appui.
- **Historique** : séries lues récemment, même hors bibliothèque, avec reprise en 1 appui.
- **Explorer** : recherche globale et parcours des catalogues de tes extensions installées.
- **Extensions** : ajout de dépôts Tachiyomi/Mihon (`…/index.pb` ou `…/index.min.json`), installation et mise à jour des extensions en anglais. Rien n'est préinstallé.
- **Lecteur** : Webtoon en continu (par défaut), Manga (droite → gauche) et Pages (gauche → droite), zoom pincement/double-appui, préchargement en RAM des pages suivantes.
- **Mini-WebView Cloudflare** : ouverte directement si un site demande une vérification (cookies partagés).
- **Réglages** : thème (Sombre / AMOLED / Clair), mode de lecture, export/restauration manuelle de sauvegarde JSON, vidage du cache images, mise à jour de l'appli et journal des erreurs.

Aucune tâche de fond ni service permanent : consommation batterie et mémoire réduite au minimum.

## Développement

Chaque push sur `main` compile et **publie** l'APK, que l'appli propose ensuite en mise à jour.
Travaille donc sur une autre branche : GitHub y vérifie seulement la compilation, sans rien publier.

La clé de signature (`app/yomu.keystore`) doit rester la même, sinon les mises à jour
ne s'installent plus par-dessus l'appli existante.

Compiler sur ton PC (facultatif, avec JDK 17 et le SDK Android) :

```powershell
.\gradlew.bat assembleRelease
```

### Structure

```
app/src/main/java/
├── com/yomu/reader/
│   ├── MainActivity.kt / YomuApplication.kt   démarrage, cache d'images
│   ├── model/       modèles (série, chapitre)
│   ├── net/         client HTTP, cookies Cloudflare
│   ├── source/      interface Source
│   ├── tachi/       dépôts et extensions Tachiyomi/Mihon
│   ├── data/        bibliothèque, caches LRU, réglages, mise à jour, journal
│   └── ui/          écrans (Biblio, Historique, Explorer, Extensions, Fiche, Lecteur, Réglages)
└── eu/kanade/tachiyomi/, mihon/, tachiyomi/   API reprise de Mihon (Apache 2.0)
```

Les règles pour les IA de code sont dans [AGENTS.md](AGENTS.md).
