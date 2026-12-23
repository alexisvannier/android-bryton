# Bryton FIT et Bryton Traces

Récupère les sorties d'un compteur Bryton **Rider One** en `.fit`, sans passer par le cloud de Bryton, puis les affiche dans Home Assistant.

| App | Rôle | Dossier |
|---|---|---|
| **Bryton FIT** (Android) | Télécharge les sorties du compteur en Bluetooth | `app/` |
| **Bryton Traces** (Home Assistant) | Liste les sorties, avec carte et courbes | `homeassistant/bryton_traces/` |

Les deux apps sont indépendantes : les `.fit` passent de l'une à l'autre par un import manuel.

Projet personnel, sans lien avec Bryton. Testé uniquement avec un Rider One et un OnePlus Nord 4 (Android 16).

## Bryton FIT (Android)

Il faut Android 13 ou plus récent, et un Rider One déjà appairé au téléphone.

### Installer

Compile l'APK (voir [Développement](#développement)), copie-le sur le téléphone et ouvre-le. Pour une mise à jour, installe-le par-dessus la version en place : désinstaller l'app lui fait oublier les sorties déjà récupérées.

### Utiliser

1. Force l'arrêt de Bryton Active : les deux apps se gênent si elles parlent au compteur en même temps.
2. Ouvre Bryton FIT, touche **Démarrer** et accepte les autorisations.
3. Allume le compteur. Les nouvelles sorties se téléchargent à chaque connexion, avec un compteur du type `1/80`.

Les fichiers sont dans `Téléchargements/BrytonFit`.

| Bouton | Effet |
|---|---|
| **Démarrer / Arrêter** | Lance ou arrête l'écoute du compteur |
| **Vérifier maintenant** | Cherche de nouvelles sorties sans attendre une reconnexion |
| **Quitter** | Arrête l'écoute et ferme l'app |
| **Arrêter** (notification) | Arrête l'écoute sans ouvrir l'app |

L'app ne se relance jamais seule. Si Android la ferme, rouvre-la et touche **Démarrer**.

### Limites

- Le compteur efface ses plus anciennes sorties pour enregistrer les nouvelles : synchronise régulièrement.
- Une sortie dont la somme de contrôle est fausse n'est pas enregistrée. Elle est redemandée à chaque synchronisation.
- L'app n'a pas la permission Internet : elle ne peut rien envoyer. Elle ne supprime rien sur le compteur.

## Bryton Traces (Home Assistant)

Il faut une installation avec la boutique d'applications (Home Assistant OS), en `aarch64` ou `amd64`.

### Installer

1. Dans **Paramètres > Applications > Installer une application**, ouvre le menu en haut à droite, puis **Dépôts**.
2. Ajoute `https://github.com/alexisvannier/android-bryton`.
3. Ouvre **Bryton Traces**, installe, démarre, puis active « Afficher dans la barre latérale ».

L'image est construite par Home Assistant : la première installation peut prendre quelques minutes.

Une copie installée depuis `/addons` est une app distincte, avec sa propre base. Ses sorties ne passent pas automatiquement dans celle installée depuis ce dépôt.

L'utilisation, les options et les données échangées avec l'extérieur sont décrites dans la [documentation de l'app](homeassistant/bryton_traces/DOCS.md).

## Développement

### Android

Il faut un JDK 17 et le SDK Android 36, indiqué par `sdk.dir` dans `local.properties`.

    ./gradlew testDebugUnitTest lintDebug assembleRelease

L'APK est créé dans `app/build/outputs/apk/release/`. Il est signé avec la clé de débogage de l'ordinateur : compilé sur une autre machine, il ne peut pas mettre à jour l'app déjà installée.

### Home Assistant

Il faut [uv](https://docs.astral.sh/uv/). Depuis `homeassistant/bryton_traces` :

    uv run --no-project --with fitdecode==0.11.0 python -m unittest discover -s tests -t .
    uv run --no-project --with fitdecode==0.11.0 python -m traces --dev --data /tmp/bryton-traces

### Autres fichiers

- `PLAN.md` : plan de départ et description du protocole Bluetooth du compteur.
- `extract_fit.py` : reconstitue des `.fit` à partir des journaux Android d'une synchronisation de Bryton Active.
