# NAI Bridge pour Android (arm64)

Version Android de NAI Bridge, avec les mêmes fonctions que la version Windows et un assistant IA qui peut tourner directement sur le téléphone.

## Installation

1. Téléchargez `NAI-Bridge-Android-arm64.apk` depuis la dernière release `android-…` du dépôt (onglet Releases).
2. Ouvrez le fichier et autorisez l'installation d'applications inconnues si Android le demande.
3. Pour les versions suivantes : menu ⋮ › « Mises à jour : vérifier et installer », ou installez le nouvel APK par-dessus.

Android 8 ou plus, processeur 64 bits ARM (presque tous les téléphones récents).

## Fonctions (comme sur Windows)

- **Confirmation 18+** au démarrage (déclaration conservée 30 jours, réinitialisable dans le menu ⋮ ou les Réglages).
- **Galerie** : la même interface que Windows (`NAIBridge-Windows-DotNet/ui`, copiée à la compilation). Recherche Rule34 `novelai` (Tout / 2D / 3D), 50 PNG originaux par page, métadonnées NovelAI vérifiées (texte PNG et « stealth » dans la couche alpha), images modifiées refusées sauf comptes vérifiés (même `PostPolicy`), favoris, téléchargement du PNG original.
- **Importer** : ouvre NovelAI et injecte le PNG avec le même script `direct-import.js` que Windows. Aucune génération n'est lancée automatiquement.
- **NovelAI** intégré, session conservée. Les images générées téléchargées depuis NovelAI vont dans Images › NAI Bridge. Menu ⋮ : affichage ordinateur ou mobile.
- **Assistant IA** sous NovelAI (téléphone en portrait) ou à droite (paysage, tablette) : lit les champs de l'éditeur, discute en français, propose une modification d'un seul champ, insérée **uniquement** avec « Appliquer dans NovelAI » (vérifiée ensuite, sinon copiée dans le presse-papiers). « Modifier les champs » pour l'édition manuelle, ajout des emplacements Character Prompts (« 2 filles et 1 garçon »), recherche des tags Danbooru, recherche Internet facultative (clé Ollama Web Search ou Wikipédia) avec confirmation de chaque requête. Le modèle se choisit en haut du panneau Assistant (liste + bouton « Télécharger un modèle »), ou via le menu ⋮ › « Modèles IA ».
- **Mises à jour** depuis les releases GitHub `android-<numéro>` de ce dépôt.

## Modèles IA

Deux moteurs, au choix dans la liste en haut du panneau Assistant. Le bouton « Télécharger un modèle » (aussi dans le menu ⋮ › « Modèles IA ») ouvre le catalogue : les 8 modèles GGUF avec leur taille, un badge « Recommandé » sur Dolphin 3.0 Llama 3.2 1B (le plus léger), et la progression du téléchargement. Après l'installation, le modèle est sélectionné automatiquement et l'analyse de la page se lance dès que les champs NovelAI sont visibles. S'il n'y a encore aucun modèle, un encadré le dit clairement.


- **Sur le téléphone (llama.cpp)**, sans serveur. Modèles GGUF Q4_K_M téléchargés depuis Hugging Face, vérifiés par SHA-256 et stockés dans l'espace privé de l'application :
  | Modèle | Taille | Conseil |
  | --- | --- | --- |
  | Dolphin 3.0 Llama 3.2 1B | 0,81 Go | le plus rapide, 4 Go de RAM |
  | Dolphin 3.0 Qwen2.5 1.5B | 0,99 Go | rapide |
  | Dolphin 2.9.4 Gemma 2 2B | 1,71 Go | 6 Go de RAM |
  | Dolphin 2.6 Phi-2 2.7B | 1,79 Go | équivalent de dolphin-phi:2.7b |
  | Dolphin 3.0 Qwen2.5 3B | 1,93 Go | 8 Go de RAM |
  | Dolphin 3.0 Llama 3.2 3B | 2,02 Go | le plus fiable, 8 Go de RAM |
  | Llama 3.2 3B Instruct | 2,02 Go | modèle Meta officiel |
  | Gemma 2 2B Instruct | 1,71 Go | modèle Google officiel |

  L'application affiche la RAM du téléphone et prévient si un modèle est trop lourd. Le téléchargement reprend un fichier partiel s'il est interrompu, affiche la progression en Mo et la vitesse, et bascule sur un miroir si Hugging Face ne répond pas. En cas d'échec, un bouton « Réessayer » apparaît. « Importer un fichier .gguf » accepte aussi un modèle déjà présent sur le téléphone. Le moteur llama.cpp tourne dans un processus séparé et est compilé pour un processeur ARMv8-A de base (sans instructions dotprod/SVE/SME), afin de ne plus faire planter toute l'application sur les téléphones plus anciens. Si un chargement échoue, un message s'affiche à la place d'un plantage ; le bouton « Copier le journal » dans Réglages permet d'envoyer le diagnostic.
- **Ollama sur votre PC** (facultatif, pour les gros modèles Dolphin 7B à 8x7B du catalogue Windows) : sur le PC, lancez `OLLAMA_HOST=0.0.0.0 ollama serve`, puis indiquez `http://<IP-du-PC>:11434` dans Réglages. Le téléphone et le PC doivent être sur le même réseau.

## Identifiants Rule34

Saisis dans Réglages, chiffrés avec une clé du Keystore Android, jamais intégrés à l'APK (qui est public).

## Compilation

`.github/workflows/android.yml` compile l'APK (tests unitaires, llama.cpp `b12870` via le NDK, backend CPU ARMv8-A conservateur) et publie une release `android-<1000 + numéro du build>` qui n'est **pas** marquée « latest », pour que l'updater Windows continue de pointer vers les builds Windows.

En local : JDK 17, SDK Android (plateforme 36, NDK 29.0.13113456, CMake 3.31.6), Gradle 8.14.3, puis `gradle assembleRelease` dans ce dossier.
