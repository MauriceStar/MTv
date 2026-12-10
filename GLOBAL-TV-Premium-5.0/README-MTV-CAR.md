# MTv Car — édition automobile

Application Android indépendante destinée aux écrans automobiles tactiles.

## Appareil de référence
- Android 12
- 2 Go de RAM
- Paysage, résolution de référence 1024 × 600
- Interface prévue pour s'adapter aux résolutions paysage supérieures (1280 × 720, 1920 × 1080 et formats voisins).

## Isolation
- Module Android autonome : `:car`
- Identifiant d'application : `com.globaltv.car`
- Le module `:app` de MTv Standard n'est pas modifié par les adaptations de MTv Car.
- Cette branche `feature/mtv-car-edition` est séparée des branches de production Standard et Pro.

## État initial
Cette première base reprend le moteur fonctionnel de MTv Standard pour établir une compilation autonome. L'interface automobile, les tailles adaptatives, le profil mémoire 2 Go et les comportements de reprise après coupure seront traités dans les étapes suivantes. Cette base n'est pas encore une version automobile finale ni une version certifiée pour une utilisation en conduite.

## Compilation
Depuis `GLOBAL-TV-Premium-5.0` :
`gradle :car:assembleDebug`

APK : `car/build/outputs/apk/debug/car-debug.apk`
