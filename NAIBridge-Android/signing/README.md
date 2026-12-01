# Signature de l'APK Android

Android n'installe une mise à jour par-dessus l'ancienne version que si les deux APK sont signés avec la même clé.
Le workflow `android.yml` signe donc toujours avec une clé stable :

1. si les secrets `ANDROID_KEYSTORE_BASE64` et `ANDROID_KEYSTORE_PASSWORD` (et `ANDROID_KEY_ALIAS`) existent, il les utilise ;
2. sinon il utilise `nai-bridge-android.p12.b64` (PKCS12 encodé en base64, alias `naibridge`, mot de passe `naibridge-android`).

La clé de repli est publique : elle ne sert qu'à garder des mises à jour installables pour une application installée hors Play Store.
Pour une clé privée, créez les secrets ci-dessus (changer de clé oblige à désinstaller une fois l'application).
