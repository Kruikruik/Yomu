# Yomu — résumé du projet pour les IA de code

Yomu est une appli Android (Kotlin + Jetpack Compose) pour lire webtoons et mangas, dans l'esprit de Tachiyomi, en plus léger.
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
- Scans en anglais uniquement : `READING_LANG` dans `Source.kt`. Les sources d'autres langues sont masquées, mais restent lisibles si une série de la bibliothèque les utilise.
- Lecture de haut en bas (mode Webtoon) par défaut.
- Appli rapide et légère, avec mise à jour depuis GitHub dans l'appli.
- Aucune extension ni aucun dépôt d'extensions préinstallé, et aucune source intégrée proposée : seulement ce que l'utilisateur installe. MangaDex et Webtoon intégrés ne servent plus qu'aux séries déjà en bibliothèque (`SourceManager.retired`) : ne pas les supprimer.

## Technique
- compileSdk/targetSdk 35, minSdk 26, JDK 17, Kotlin 2.4.21, AGP 8.7.3, OkHttp 5.3.2 (la 5.4 exige compileSdk 36), Coil 2.7.0, jsoup, WorkManager.
- Version : `2.0.<numéro de build GitHub>`, calculée dans `app/build.gradle.kts`. Ne pas la modifier à la main.
- La version publiée passe par R8 : une classe utilisée par réflexion ou par les extensions doit être gardée dans `app/proguard-rules.pro`.
- Pas de base de données : fichiers JSON dans `filesDir` (`library.json`, `chapters.json`, `bookmarks.json`, `extensions-state.json`, `tachi-state.json`, `tachi-memo/`) et SharedPreferences `yomu`.
- `library.json` est lu tout de suite au démarrage, exprès : en arrière-plan, une sauvegarde ou un ajout précoce écraserait la bibliothèque.
- `Library.storedChapters` ne doit pas être limité : la détection des nouveaux chapitres compare avec ces listes.
- Vérification lancée depuis un écran : `Library.refreshFromScreen()`, sinon elle s'arrête quand on change d'écran.
- Compiler sur le PC (facultatif, demande JDK 17 + SDK Android) : `.\gradlew.bat assembleRelease`.

## Où trouver quoi (`app/src/main/java/`)
- `com/yomu/reader/YomuApplication.kt` : démarrage. L'ordre compte, les extensions sont chargées avant `Library`.
- `com/yomu/reader/source/` : interface `Source`, `SourceManager`, fichiers locaux, anciennes sources intégrées (MangaDex, Webtoon).
- `com/yomu/reader/extension/` : extensions JSON importées par l'utilisateur. Format dans `docs/extensions.md`.
- `com/yomu/reader/tachi/` : dépôts et extensions APK Tachiyomi/Mihon, adaptés à l'interface `Source`.
- `eu/kanade/tachiyomi/`, `mihon/`, `tachiyomi/` : API reprise de Mihon (Apache 2.0). Les extensions en dépendent : ne pas renommer ni « nettoyer ».
- `com/yomu/reader/data/` : bibliothèque, téléchargements, imports, sauvegardes, mises à jour, journal des erreurs.
- `com/yomu/reader/ui/` : écrans. Navigation dans `Root.kt`, lecteur dans `ReaderScreen.kt`, réglages dans `MoreScreen.kt`.

## État (décembre 2026)
Fait :
- bibliothèque avec catégories, statuts, notes et statistiques ; historique et nouveautés ;
- lecteur en 3 modes, webtoon en continu, touches de volume, recadrage des bords ;
- téléchargements en arrière-plan, notifications de nouveaux chapitres ;
- imports Tachiyomi/Mihon, MyAnimeList, AniList et listes de titres ; liste « À retrouver » ;
- sauvegarde automatique ; navigateur intégré avec favoris et cookies ;
- extensions JSON, puis dépôts et extensions Tachiyomi/Mihon (`index.pb` et `index.min.json`).

Connu :
- MANGA Plus a été retiré : le site refusait l'accès (403).
- Certains dépôts d'extensions réservent l'accès à Mihon. C'est leur choix, pas un bug de Yomu.
- Les extensions keiyoushi vérifient par leur nom que `UncaughtExceptionInterceptor`, `UserAgentInterceptor` et `CloudflareInterceptor` sont dans le client de `NetworkHelper` : ne pas les renommer.
- Vérification Cloudflare : jamais résolue automatiquement (choix du projet). Un message invite à la faire dans le navigateur intégré.
- QuickJS et `imagedecoder` ne sont pas fournis : les quelques extensions qui en ont besoin affichent une erreur.

Idées évoquées, pas faites :
- interface : accès direct à la file de téléchargement, erreurs réseau en français simple, bouton « Continuer » plus grand sur les couvertures, contraste des chapitres lus ;
- message clair quand un dépôt d'extensions n'accepte que Mihon ;
- synchro AniList dans les deux sens (seul l'import existe) ;
- mode double page ;
- vraie base de données à la place du JSON, utile pour une très grosse bibliothèque.

## Déboguer
Demander à l'utilisateur le journal des erreurs de l'appli : Plus → Diagnostic, puis copier.
