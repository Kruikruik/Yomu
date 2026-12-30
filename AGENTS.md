# Yomu — résumé du projet pour les IA de code

Yomu est une appli Android (Kotlin + Jetpack Compose) minimaliste et légère pour lire webtoons et mangas avec des extensions Tachiyomi/Mihon.
Dépôt : https://github.com/Kruikruik/Yomu (public). Réponds à l'utilisateur en français, simplement.

## Règles à respecter
- **Ne pousse jamais directement sur `main`** : chaque push sur `main` compile et publie l'APK, que l'appli propose ensuite en mise à jour. Travaille sur une branche. Pousse, fusionne ou publie seulement quand l'utilisateur le demande.
- Pousser une autre branche lance `check.yml` : compilation seule, rien n'est publié. C'est le moyen normal de vérifier le code.
- Ne remplace pas `app/yomu.keystore` et ne change pas `applicationId` : sinon les mises à jour ne s'installent plus par-dessus l'appli existante et la bibliothèque est perdue.
- Ne change pas le format des fichiers de données ni les `id` des sources sans migration : ils servent de clés à la bibliothèque.
- Fais des changements ciblés. Ne réécris pas un fichier entier pour une petite modification.
- Textes de l'appli, commentaires et messages de commit : en français.
- Dis clairement ce qui a été vérifié et ce qui ne l'a pas été. Il n'y a aucun test automatique : une compilation réussie ne prouve pas que ça marche sur le téléphone.

## Choix de l'utilisateur
- Appli la plus légère et fluide possible : uniquement **lire**, **gérer les extensions** et garder l'**historique** de lecture (pas de téléchargements hors-ligne, pas de tâches de fond/WorkManager, pas de suivi/notes/stats/favoris/imports externes/fichiers locaux/sources intégrées).
- Scans en anglais uniquement : `READING_LANG` dans `Source.kt`. Les sources d'autres langues sont masquées, mais restent lisibles si une série de la bibliothèque les utilise.
- Lecture de haut en bas (mode Webtoon en continu) par défaut ; modes Manga et Pages + zoom conservés.
- Mise à jour depuis GitHub dans l'appli.
- Aucune extension ni aucun dépôt préinstallé : seulement ce que l'utilisateur ajoute dans l'onglet Extensions.

## Technique
- compileSdk/targetSdk 35, minSdk 26, JDK 17, Kotlin 2.4.21, AGP 8.7.3, OkHttp 5.3.2 (la 5.4 exige compileSdk 36), Coil 2.7.0, jsoup (requis par les extensions).
- Version : `2.0.<numéro de build GitHub>`, calculée dans `app/build.gradle.kts`. Ne pas la modifier à la main.
- La version publiée passe par R8 : une classe utilisée par réflexion ou par les extensions doit être gardée dans `app/proguard-rules.pro`.
- Pas de base de données ni de WorkManager : fichiers JSON dans `filesDir` (`library.json`, `chapters.json`, `tachi-state.json`, `tachi-memo/`) et SharedPreferences `yomu`.
- `library.json` est lu tout de suite au démarrage, exprès : en arrière-plan, une sauvegarde ou un ajout précoce écraserait la bibliothèque. Les écritures pendant le défilement sont regroupées (2,5 s) puis forcées dans `MainActivity.onStop()` et à la sortie du lecteur (`Library.flushSave()`).
- `Library.storedChapters` ne doit pas être limité : la détection des nouveaux chapitres compare avec ces listes. En revanche, `MangaCache` et `ChapterCache` sont des LRU bornés.
- Vérification lancée depuis un écran : `Library.refreshFromScreen()`, sinon elle s'arrête quand on change d'écran.
- Lecteur : `PageImage` utilise `AsyncImage` (sans sous-composition) avec `buildPageRequest()` partagé avec le préchargement mémoire (+1 en RAM à la largeur d'écran, +2..+4 sur disque sans décodage) ; ne pas passer `currentPage` en `initialPage` au lecteur (provoquerait une recomposition à chaque page).
- Images : `SingleFlightInterceptor` évite de télécharger deux fois la même page (préchargement + affichage) ; `precision(INEXACT)` empêche d'agrandir les petites images. Ne pas les retirer : batterie et données.
- `TachiSource.fetchImage()` ne doit lever que des `IOException` : toute autre exception dans un intercepteur OkHttp ferme l'appli.
- `LaunchedEffect` : ne jamais mettre dans ses clés un état que l'effet modifie lui-même (boucle de requêtes déjà vue dans `BrowseScreen`).
- Lecteur : l'écran reste allumé 5 min après le dernier toucher, puis Android reprend la main.
- Compiler sur le PC (facultatif, demande JDK 17 + SDK Android) : `.\gradlew.bat assembleRelease`.

## Où trouver quoi (`app/src/main/java/`)
- `com/yomu/reader/YomuApplication.kt` : démarrage (extensions avant `Library`) et config Coil (cache disque 200 Mo, cache RAM 20 %, `okHttpClient` différé).
- `com/yomu/reader/source/` : interface `Source`, `SourceManager`.
- `com/yomu/reader/tachi/` : dépôts (`index.pb` et `index.min.json`) et extensions APK Tachiyomi/Mihon, adaptés à `Source` avec index O(1).
- `eu/kanade/tachiyomi/`, `mihon/`, `tachiyomi/` : API reprise de Mihon (Apache 2.0). Les extensions en dépendent : ne pas renommer ni « nettoyer ».
- `com/yomu/reader/data/` : bibliothèque (`Library`), caches LRU (`Cache`), réglages (`Prefs`), mise à jour (`AppUpdater`), journal des erreurs (`CrashLog`).
- `com/yomu/reader/ui/` : 5 onglets dans `Root.kt` (`Biblio`, `Historique`, `Explorer`, `Extensions`, `Réglages`), lecteur dans `ReaderScreen.kt`, mini-WebView Cloudflare dans `WebViewScreen.kt`.

## Connu
- Certains dépôts d'extensions réservent l'accès à Mihon. C'est leur choix, pas un bug de Yomu.
- Les extensions keiyoushi vérifient par leur nom que `UncaughtExceptionInterceptor`, `UserAgentInterceptor` et `CloudflareInterceptor` sont dans le client de `NetworkHelper` : ne pas les renommer.
- Vérification Cloudflare : jamais résolue automatiquement (choix du projet). Un bouton ouvre la mini-WebView intégrée (cookies partagés).
- QuickJS et `imagedecoder` ne sont pas fournis : les quelques extensions qui en ont besoin affichent une erreur.

## Déboguer
Demander à l'utilisateur le journal des erreurs de l'appli : Réglages → Journal des erreurs, puis copier.
