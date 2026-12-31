# Sécurité et autorisations

Le résumé est dans le [README](../README.md). Voir aussi la [politique de confidentialité](https://thomaszimmer13.github.io/indexnotes-site/confidentialite.html).

## Autorisations demandées

- **Microphone** : notes vocales. Demandée au premier enregistrement, facultative.
- **Notifications** : rappels et enregistrement en cours. Facultative.
- **Alarmes exactes** : rappels à l'heure dite. Facultative.
- **Démarrage avec le téléphone** : remettre les rappels en place. Accordée à l'installation.
- **Internet et état du réseau** : synchronisation, modèles Whisper, clé Gemini, mises à jour. Accordée à l'installation.
- **Installer des applications** (version google seulement) : mises à jour et « Mes autres applications ». Android demande l'accord.

## Ce qui sort du téléphone

Rien n'est envoyé à l'auteur : ni statistiques, ni rapports de plantage. L'app ne contacte que :

- **Google Drive** ou **votre serveur WebDAV**, si vous activez la synchronisation ;
- **Hugging Face**, pour télécharger un modèle Whisper que vous avez choisi ;
- **Google Gemini**, si vous enregistrez votre clé et demandez une transcription ;
- **GitHub** (version google), une fois par jour au plus pour chercher une mise à jour, ou pour installer une autre application. La recherche quotidienne se désactive dans les réglages.

S'y ajoute **ML Kit** (version google), le composant de Google qui lit le texte des photos. La lecture se fait sur le téléphone, mais ML Kit peut envoyer à Google des [données techniques](https://developers.google.com/ml-kit/android-data-disclosure) : modèle du téléphone, identifiant, durées, erreurs. Jamais la photo ni le texte.

La dictée passe par le service vocal du téléphone, qui a ses propres règles.

## Protections

- **Google Drive** : accès limité aux fichiers d'IndexNotes (`drive.file`). L'app ne voit jamais le mot de passe du compte.
- **WebDAV** : https obligatoire.
- **Secrets** (mot de passe WebDAV, clé Gemini, clés de chiffrement) : chiffrés par une clé du Keystore d'Android, qui ne quitte pas le téléphone.
- **Notes verrouillées** : texte chiffré avant la synchronisation (AES-256-GCM). Elles se reverrouillent après le délai choisi, et ne peuvent pas être capturées à l'écran.
- **Code de récupération** : le seul moyen d'ouvrir les notes verrouillées sur un autre appareil. Il n'est jamais envoyé.
- **Dossiers partagés chiffrés** : une clé par dossier, remise à chaque appareil (X25519, AES-256-GCM). Retirer un accès change la clé.
- **Sauvegardes avec mot de passe** : AES-256-GCM, clé tirée du mot de passe par Argon2id.
- **Mises à jour** : empreinte, signature et numéro vérifiés avant l'installeur d'Android.
- **Sauvegarde Google** et transfert d'appareil d'Android : désactivés pour les données de l'app.

## Limites

- Les notes **non verrouillées** ne sont pas chiffrées par IndexNotes sur Google Drive ou sur votre serveur.
- Le **titre** d'une note verrouillée reste lisible sur le serveur, sauf si le « Nouveau format des fichiers » est activé dans les réglages.
- **Sur le téléphone**, les notes sont dans l'espace privé de l'app, protégé par Android. IndexNotes n'y ajoute pas de chiffrement, même pour une note verrouillée.
- Une **sauvegarde sans mot de passe** est lisible par qui obtient le fichier, notes verrouillées comprises.
- Un **code de récupération** ou un **mot de passe de sauvegarde** oublié ne se retrouve pas.
