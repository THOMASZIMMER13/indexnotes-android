# Fonctions en détail

Le résumé est dans le [README](../README.md).

## Ranger

- Dossiers et sous-dossiers, avec leur nombre de notes. Le mode « Modifier » permet de les renommer, déplacer et supprimer ; ces actions sont aussi dans le menu de TalkBack.
- Notes triées par date de modification, date de création ou titre. Les notes épinglées restent en tête.
- Étiquettes : écrire par exemple `#courses` dans une note suffit.
- « Supprimées récemment » garde notes et dossiers 30 jours, pour les restaurer ou les effacer tout de suite.

## Écrire

- Enregistrement automatique, annulation, nombre de mots et de caractères.
- Titres, puces et cases à cocher, au format Markdown.
- Liens entre notes : `[[Titre d'une note]]`. Chaque note indique aussi celles qui la mentionnent. Un lien suit la note si on la renomme.
- Dictée, avec le service vocal du téléphone.
- Versions précédentes : 20 au plus, pendant 90 jours, sur ce téléphone seulement.
- Un texte partagé ou sélectionné dans une autre app peut être ajouté à IndexNotes.
- Partage d'une note, et export en Markdown ou en texte simple.

## Écouter

- Détail lu pour chaque note, à choisir dans les réglages : « Détaillé », « Normal » ou « Bref ».
- Mode lecture, et lecture à voix haute avec vitesse et hauteur réglables.

## Au clavier

| Raccourci | Action |
|---|---|
| Ctrl+K | Liste des commandes |
| Ctrl+N | Nouvelle note |
| Ctrl+L | Toutes les notes |
| Ctrl+T | Tâches et actions |
| Ctrl+Maj+H | Accueil |
| Ctrl+virgule | Réglages |

## Pièces jointes et voix

- Fichiers et photos de 25 Mo au plus. Le texte des photos est lu sur le téléphone (version google).
- Notes vocales, écran éteint compris.
- Transcription sur le téléphone avec Whisper, sans rien envoyer. Le modèle se télécharge une seule fois, au choix : Tiny (32 Mo), Base (60 Mo), Small (190 Mo) ou Large v3 Turbo (574 Mo). Il faut un processeur ARM 64 bits.
- En option, transcription avec votre propre clé Gemini : l'enregistrement est alors envoyé à Google. Jamais pour une note verrouillée.

## Synchroniser

- Au choix : Google Drive (version google), ou un serveur WebDAV en https (les deux versions).
- À l'ouverture, après chaque modification, au retour du réseau, à la demande, et si on le souhaite en arrière-plan toutes les 15 minutes.
- Un fichier absent du serveur n'est jamais pris pour une suppression : la note est renvoyée.
- L'app fonctionne entièrement hors ligne.
- Un journal lisible explique ce qui n'a pas marché, sans texte de note ni mot de passe.

## Partager un dossier

- Par Google Drive, avec les personnes choisies, en lecture seule ou en modification. Chacune doit avoir la version google d'IndexNotes.
- Le dossier peut être chiffré : Google ne peut alors pas lire son contenu. Un dossier chiffré demande l'accès en modification.

## Sauvegarder et importer

- Sauvegarde ZIP complète (notes, pièces jointes, versions), à la demande ou chaque semaine dans un dossier choisi. Les 5 dernières sauvegardes automatiques sont gardées.
- Mot de passe facultatif, qui chiffre toute la sauvegarde.
- Restauration sans doublons, par exemple pour changer de téléphone.
- Import de fichiers Markdown, texte ou HTML, d'un export Google Keep (Takeout), ou d'un ZIP qui les contient.

## Les deux versions

| | IndexNotes (google) | IndexNotes libre |
|---|---|---|
| Google Drive et partage de dossiers | oui | non |
| Serveur WebDAV | oui | oui |
| Texte des photos | oui | non |
| Mise à jour depuis l'app | oui | non |
| Composants de Google | oui | aucun |

Elles s'installent côte à côte. Les notes passent de l'une à l'autre par une sauvegarde ZIP ou par le même serveur WebDAV.
