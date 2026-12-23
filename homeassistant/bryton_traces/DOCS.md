# Bryton Traces

## Utilisation

- **Ajouter des .fit** : choisis un ou plusieurs fichiers. Sur le téléphone, ils sont dans `Téléchargements/BrytonFit`. Une sortie déjà présente n'est pas ajoutée deux fois.
- **Choisir une période** : touche une année, puis un mois. La page s'ouvre sur le mois le plus récent.
- **Ouvrir une sortie** : touche sa ligne. Survole une courbe, ou touche le tracé, pour suivre le même point sur la carte et les courbes.
- **Corbeille** : efface définitivement la sortie de la base, après confirmation.

L'entrée « Sorties vélo » du menu n'est visible que par les administrateurs.

## Option

`relief` (activée par défaut) : calcule l'altitude et le dénivelé. Le Rider One ne les mesure pas, ce sont donc des estimations d'après le relief du terrain.

## Données envoyées à l'extérieur

- Les sorties restent dans Home Assistant (`/data/rides.db`), et dans ses sauvegardes.
- La carte charge ses images depuis OpenStreetMap, qui voit donc la zone affichée.
- Le relief est téléchargé une fois par carré de 1°, soit 26 Mo sur le disque. Seul le nom du carré, comme `N48E002`, est demandé.

## Installation

Ajoute le dépôt `https://github.com/alexisvannier/android-bryton` dans la boutique d'applications (menu en haut à droite, « Dépôts »), puis installe « Bryton Traces ».

## Installation locale

1. Copie ce dossier dans `/addons/bryton_traces` sur Home Assistant (partage Samba `addons`, ou SSH).
2. Dans la boutique d'applications, menu ⋮, choisis « Rechercher des mises à jour ».
3. Ouvre « Bryton Traces » dans la section locale, installe, démarre, puis active « Afficher dans la barre latérale ».

## Développement

    uv run --no-project --with fitdecode==0.11.0 python -m traces --dev --data /tmp/bryton-traces
    uv run --no-project --with fitdecode==0.11.0 python -m unittest discover -s tests -t .

## Sources

Carte : © OpenStreetMap contributors. Affichage : Leaflet (licence BSD-2). Relief : Terrain Tiles (Mapzen, AWS Open Data), données SRTM et autres.
