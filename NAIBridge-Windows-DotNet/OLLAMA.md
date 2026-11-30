# Assistant Ollama — Windows

Installer Ollama depuis https://ollama.com/download. Lancer Ollama (ou `ollama serve` si le serveur n'est pas déjà actif). Dans NAI Bridge, ouvrir NovelAI puis le bouton Assistant Ollama.

Le catalogue est limité aux quatre modèles Dolphin sélectionnés. Les tailles annoncées sont approximatives (bibliothèque Ollama); les tailles des modèles installés sont lues via /api/tags. Le téléchargement passe par /api/pull et affiche les octets des couches connues. Aucun modèle n'est téléchargé sans action de l'utilisateur.

Modes : création, correction, négatif et traduction en tags anglais. Sélection explicite du champ NovelAI et aperçu modifiable. L'assistant n'envoie aucune commande de génération d'image. Les tags proposés ne sont pas systématiquement validés contre Danbooru.

Recherche Internet facultative : clé personnelle Ollama Web Search (https://ollama.com/settings/keys) saisie dans la fenêtre ou variable locale OLLAMA_API_KEY ; sinon recherche Wikipédia anglophone. Le modèle propose une requête si le champ est vide. Chaque requête externe est confirmée, les sources sont affichées et les extraits servent de contexte non fiable. La clé n'est pas enregistrée ni envoyée au modèle. Aucune modification des secrets Rule34 ou du keystore Android.
