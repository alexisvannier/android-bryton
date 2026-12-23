# Plan : app Android de sauvegarde des .fit du Rider One

> Plan de départ, conservé pour la description du protocole. L'app finale télécharge elle-même
> les sorties, Bryton Active arrêté, au lieu d'écouter sa synchro. Voir le [README](README.md).

## Objectif

Enregistrer chaque sortie du Rider One dans un dossier du téléphone, avant ou
indépendamment de son envoi au cloud Bryton. Sans root, sans PC, sans modifier l'app Bryton.

## Principe

Sur Android, plusieurs apps peuvent partager la liaison Bluetooth LE d'un même appareil.
Notre app s'abonne au canal de données du compteur et reçoit une copie des paquets.

- **Mode écoute (principal)** : pendant la synchro Bryton, l'app reconstitue les .fit.
  Elle n'envoie aucune commande au compteur.
- **Mode récupération (bouton)** : l'app demande elle-même la liste ou un fichier précis.
  Sert aux sorties manquées, ou sans l'app Bryton.

L'app ne demande pas la permission INTERNET : elle ne peut rien envoyer.

## Protocole (code de Bryton Active 3.0.113 et synchro du 2026-12-23)

Service `454D7788-A122-058D-9B42-9D0F3772AF82`

| Canal | UUID | Usage |
|---|---|---|
| Commande | `454D2288-A122-058D-9B42-9D0F3772AF82` | écriture des requêtes, statut en notification |
| Données | `454D1188-A122-058D-9B42-9D0F3772AF82` | notifications contenant les fichiers |

Requêtes, `seq` allant de 0 à 7, octet 1 = `seq << 2` :

| Commande | Octets |
|---|---|
| Infos appareil | `06, seq<<2` |
| Liste des sorties | `0B, seq<<2` |
| Lire un fichier | `0C, seq<<2, id (4 octets), type=1`, id en big-endian |

Réponse sur le canal de données, paquets de 20 octets au plus, entiers big-endian :

1. En-tête : `0000, nombre de paquets (2), taille du dernier (1), commande (1), ...`
2. Données : `numéro (2), contenu (18 au plus)`, numéros de 1 à N
3. Fin : `N+1 (2), type (1), contrôle (4)` = somme des octets de contenu

La liste contient 36 octets par sortie : type (1), id (4), durée (4), distance (4), etc.
L'id est l'heure de début locale, codée comme un timestamp UTC.

Commandes interdites dans l'app : `set.btnotifydev` (marque une sortie comme reçue) et
toute écriture autre que les trois requêtes ci-dessus.

## Étapes

### 0. Finir la synchro en cours
- Extraire tous les .fit valides et noter les ids incomplets.
- Rétablir les réglages de journalisation du téléphone.

### 1. Prototype d'écoute (étape décisive)
- App minimale : connexion au RiderOne déjà appairé, abonnement au canal de données, écriture
  des paquets bruts et des .fit reconstitués.
- **Validé si** : une vraie synchro Bryton produit un .fit complet au CRC correct, et Bryton
  termine sa synchro normalement.
- **Sinon** : le mode récupération devient le mode principal.

### 2. Mode récupération
- Lister, puis relire une sortie par son id, d'abord sur une des sorties incomplètes.
- **Validé si** : fichier au CRC correct, et la sortie reste disponible pour Bryton.

### 3. App utilisable
- Service de premier plan (`connectedDevice`), démarré par un bouton.
- Écran unique : état du compteur, sorties sauvegardées, erreurs, bouton « Récupérer ».
- Dossier choisi par l'utilisateur, noms `AAAA-MM-JJ_HH-MM-SS.fit`, pas de doublon.
- Écriture seulement après vérification du CRC. Notification à chaque sauvegarde.

### 4. Automatisation
- Réveil à l'apparition du compteur (CompanionDeviceManager).
- Exception d'optimisation de batterie, OxygenOS fermant facilement les services.
- Reprise après déconnexion : une sortie incomplète est signalée et proposée à la récupération.

### 5. Validation
- Tests unitaires du décodeur avec les captures réelles : paquets manquants, doublons,
  interruption, deux fichiers à la suite.
- Une semaine d'usage réel, avec comparaison à la liste de l'app Bryton.

## Technique

Kotlin, API Bluetooth d'Android sans bibliothèque tierce, minSdk 31, installation par adb.
Décodeur en Kotlin pur, porté de `extract_fit.py`, testable sans téléphone.
À installer sur le Mac : JDK 17 et outils en ligne de commande du SDK Android.

## Risques

| Risque | Parade |
|---|---|
| OxygenOS ne copie pas les notifications à une seconde app | mode récupération |
| Notre app démarre après le début de la synchro | sortie signalée, puis récupération |
| Le compteur refuse de renvoyer une sortie déjà synchronisée | l'exporter depuis l'app Bryton |
| Deux apps envoient des commandes en même temps | récupération seulement hors synchro Bryton |
| Changement de protocole par un firmware | CRC obligatoire, aucun fichier douteux enregistré |
