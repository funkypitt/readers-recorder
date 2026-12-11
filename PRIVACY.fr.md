# Politique de confidentialité — Reader's Recorder

*Dernière mise à jour : 11 décembre 2026*

Reader's Recorder (`com.freedomfighter.readersrecorder`) est publiée par Pierre Gallaz. Elle enregistre la voix au microphone ou importe les fichiers audio que vous choisissez, puis les transcrit sur votre téléphone. Elle est gratuite, sans publicité, sans compte et sans pistage.

## Données collectées par l'application

Aucune. L'application ne collecte, ne conserve ni ne transmet aucune donnée personnelle à son éditeur ni à des tiers, et n'intègre aucune bibliothèque d'analyse d'audience, de publicité ou de rapport de plantage.

## Enregistrement, import et traitement sur l'appareil

L'enregistrement n'utilise le microphone que lorsque vous le démarrez et jusqu'à ce que vous l'arrêtiez ; une notification permanente indique qu'il est en cours. Les fichiers audio que vous importez ou partagez vers l'application sont copiés dans l'espace privé de l'application sur le téléphone.

La transcription vocale (`whisper.cpp`), le découpage en paragraphes aux changements de voix, le nivelage sonore et la rédaction facultative des points principaux (`llama.cpp`) s'exécutent intégralement sur le téléphone. Aucun son ni aucun texte ne quitte l'appareil pour être transcrit ou résumé.

## Téléchargement et partage local des modèles

Lors de la première transcription (ou depuis l'écran *Modèles installés*), l'application télécharge le modèle vocal Whisper (`ggml-large-v3-turbo-q5_0.bin`, 574 Mo) depuis `huggingface.co` ; si vous activez *écrire aussi les points principaux (beta)*, elle télécharge le modèle de résumé Qwen (2,1 Go) depuis `huggingface.co`. Il s'agit de simples téléchargements HTTPS de fichiers sans aucun identifiant personnel, et vous pouvez supprimer ces modèles du téléphone à tout moment dans *Réglages → Modèles installés*.

Pour éviter un double téléchargement, les autres applications de la famille Reader's installées sur le même téléphone et signées par le même éditeur peuvent lire ces fichiers de modèles en lecture seule ; aucun enregistrement ni aucune transcription n'est accessible par ce canal.

## Export WebDAV facultatif

En dehors du téléchargement des modèles, l'application n'utilise le réseau que si vous configurez un dossier WebDAV facultatif (par exemple votre propre kDrive Infomaniak ou Nextcloud) avec l'adresse, l'identifiant et le mot de passe que vous saisissez. Lorsqu'un dossier est configuré, l'application y dépose vos enregistrements, copies nettoyées, transcriptions et points principaux, et nulle part ailleurs. Aucun autre serveur n'est contacté. Le HTTP non chiffré est refusé sauf vers `localhost`.

## Données conservées sur le téléphone et sauvegardes

Vos enregistrements, fichiers importés, copies d'écoute nettoyées, transcriptions, résumés, réglages et identifiants WebDAV éventuels restent dans le stockage privé de l'application sur le téléphone et sont supprimés à la désinstallation (ou lorsque vous les supprimez dans l'application).

La sauvegarde cloud d'Android peut copier les réglages de l'application (sans les enregistrements ni les modèles) sur le compte de sauvegarde configuré sur le téléphone ; le transfert direct d'un téléphone à un autre peut transférer vos enregistrements et transcriptions (sans les modèles). Ces deux mécanismes dépendent des réglages système de votre téléphone.

Lorsque vous choisissez d'enregistrer une copie d'un son, d'une transcription `.txt` ou d'un fichier d'identifiants, le fichier est écrit à l'emplacement que vous choisissez puis proposé au menu de partage Android.

## Coopération avec les autres applications Reader's

Lorsqu'elles sont installées et signées avec la même clé :
- **Reader's Launcher** peut lire l'état de l'enregistreur et la liste des enregistrements pour afficher ses tuiles *enregistreur* et *écouter*, et lancer ou arrêter l'enregistrement ou la lecture lorsque vous touchez ces tuiles.
- **Reader's Notes** peut recevoir la transcription d'un enregistrement sous forme de nouvelle note lorsque vous choisissez *en faire une note*.

Aucune autre application n'a accès à vos enregistrements.

## Autorisations

- **Microphone (`RECORD_AUDIO`)** : pour enregistrer la voix lorsque vous lancez un enregistrement.
- **Services de premier plan (`MICROPHONE`, `DATA_SYNC`, `MEDIA_PLAYBACK`) et verrou d'éveil** : pour que l'enregistrement, la transcription / le téléchargement de modèle et la lecture audio continuent écran éteint, toujours accompagnés d'une notification visible.
- **Notifications (`POST_NOTIFICATIONS`)** : pour afficher l'état et les boutons de commande.
- **Internet (`INTERNET`)** : uniquement pour télécharger les modèles hors ligne depuis `huggingface.co` et, si vous le configurez, exporter vos fichiers vers votre serveur WebDAV.

## Enfants

L'application ne s'adresse pas aux enfants et ne collecte de données sur personne.

## Contact

Pierre Gallaz — pierregallaz@gmail.com

Code source : https://github.com/funkypitt/readers-recorder
