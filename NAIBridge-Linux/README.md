# NAI Bridge — Linux

Même application que la version Windows : galerie Rule34 (PNG NovelAI vérifiés), import dans l’éditeur, assistant Ollama, confirmation d’âge 18+, politique des posts « modifiés », et mises à jour via les paquets `.deb`.

Les identifiants Rule34 ne sont **pas** inclus dans le paquet public. Entrez votre `user_id` et votre `api_key` dans Réglages. Ils sont stockés localement dans `~/.config/nai-bridge/credentials.json` (droits 600). L’adresse Ollama et une clé Web Search optionnelle vont dans `~/.config/nai-bridge/settings.json`.

Pour utiliser Ollama sur un PC du réseau :

```bash
OLLAMA_HOST=0.0.0.0 ollama serve
```

Puis, dans Réglages, indiquez par exemple `http://192.168.1.10:11434`.

Le bouton **NovelAI** ouvre l’éditeur dans la même fenêtre (plus fiable sous Wayland/Droi). Une barre native en haut de la fenêtre propose **← Galerie** et **✦ Assistant Ollama** ; les mêmes boutons sont aussi injectés dans la page. **← Galerie** ramène à la liste.

Le bouton **Importer une image** de la galerie ouvre un sélecteur de fichier et envoie l’image dans l’éditeur NovelAI. La liste de l’assistant affiche d’abord les modèles déjà installés dans Ollama, puis ceux du catalogue à télécharger.
