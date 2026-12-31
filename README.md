# IndexNotes

Application Android de prise de notes, rangées en dossiers et sous-dossiers comme dans l'app Notes d'iOS, et pensée d'abord pour **TalkBack**.
Logiciel libre, sans publicité ni pistage. L'interface est en français.

## Installer

Android 9 minimum. Toujours la dernière version :

- [IndexNotes](https://github.com/THOMASZIMMER13/indexnotes-android/releases/latest/download/IndexNotes.apk) (14 Mo) : la version conseillée, avec Google Drive ou un serveur WebDAV ;
- [IndexNotes libre](https://github.com/THOMASZIMMER13/indexnotes-android/releases/latest/download/IndexNotes-libre.apk) (14 Mo) : sans aucun composant de Google, donc sans Google Drive, sans partage de dossiers et sans lecture du texte des photos.

Les nouveautés de chaque version sont dans la [page des versions](https://github.com/THOMASZIMMER13/indexnotes-android/releases).

La version conseillée propose ensuite elle-même ses mises à jour, à l'ouverture. Pour la version libre, il faut télécharger le nouveau fichier et l'installer par-dessus l'ancien : les notes sont gardées.

Aucun compte n'est nécessaire : sans synchronisation, tout reste sur le téléphone.

## Accessibilité

- Chaque note est un seul élément, avec le niveau de détail de votre choix : titre seul, titre et date, ou début du texte en plus.
- Les actions d'une note ou d'un dossier sont dans le menu des actions de TalkBack.
- Des titres pour naviguer vite, et une annonce courte après chaque action.
- Un mode lecture, pour parcourir une note par ses titres.
- Des raccourcis pour clavier, dont Ctrl+K, qui ouvre la liste des commandes.

## Fonctions

- **Rangement** : dossiers, sous-dossiers, étiquettes, notes épinglées, corbeille gardée 30 jours.
- **Écriture** : titres, listes à cocher, liens entre notes, dictée, versions précédentes d'une note.
- **Recherche** dans les titres et le texte, sans tenir compte des accents, avec des filtres.
- **Tâches et rappels** : toutes les cases à cocher en attente réunies sur un écran, et une notification à l'heure choisie.
- **Pièces jointes et notes vocales**, avec transcription sur le téléphone (Whisper).
- **Synchronisation** facultative avec Google Drive ou un serveur WebDAV : NAS Synology, Nextcloud et autres.
- **Partage de dossiers** entre personnes, par Google Drive.
- **Notes verrouillées** par empreinte, visage ou code du téléphone.
- **Sauvegardes** complètes en ZIP, et **import** depuis Google Keep, Markdown, texte ou HTML.
- **Widget** avec « Nouvelle note » et les notes épinglées.

Pour aller plus loin : [fonctions en détail](docs/FONCTIONS.md).

## Sécurité et vie privée

- Aucune donnée n'est envoyée à l'auteur.
- Sur Google Drive, l'app ne voit que ses propres fichiers.
- Si une note a changé sur deux appareils, les deux textes sont fusionnés, ou gardés tous les deux.
- Une note verrouillée est chiffrée avant d'être synchronisée. Tant que le chiffrement n'est pas configuré, elle reste sur le téléphone.
- **Limite** : les autres notes ne sont pas chiffrées par IndexNotes sur Google Drive ou sur votre serveur.
- **Limite** : dans la version conseillée, le composant de Google qui lit le texte des photos peut envoyer à Google des données techniques, jamais la photo. La version libre ne le contient pas.
- **Limite** : une sauvegarde sans mot de passe est lisible par qui obtient le fichier, notes verrouillées comprises.

Le détail est dans [Sécurité et autorisations](docs/SECURITE.md) et dans la [politique de confidentialité](https://thomaszimmer13.github.io/indexnotes-site/confidentialite.html).

## Participer

- Signaler un problème ou proposer une idée : [page des tickets](https://github.com/THOMASZIMMER13/indexnotes-android/issues).
- [Compiler et publier](docs/COMPILER.md), pour les développeurs.

## Licence

GPL-3.0, voir [LICENSE](LICENSE).
