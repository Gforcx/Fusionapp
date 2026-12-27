# RoadDeck 0.5.5 pour Chevrolet Aveo

RoadDeck est une application d’accueil Android en paysage. La cible principale est un autoradio Android 10 qui prend en charge l’écran partagé. La version 11 conserve le paquet `fr.roaddeck.launcher` de la version 10.

## Première ouverture

1. Installez la mise à jour sur la version précédente. Conservez les données de l’application.
2. À l’arrêt, ouvrez Waze au moins une fois pour finir son installation. Dans **Réglages → Général**, choisissez RoadDeck comme application d’accueil pour que le système puisse le lancer au démarrage.
3. Dans **Réglages → Waze**, laissez **Ouvrir Waze au démarrage** coché. Si Android demande l’activation de l’assistant d’écran partagé, ouvrez ses réglages d’accessibilité. Une autorisation encore enregistrée est réutilisée lors de la reconnexion du service. Android reste maître de cette autorisation.
4. Dans **Réglages → Musique**, choisissez un lecteur, autorisez l’accès aux notifications si vous souhaitez utiliser les commandes et les pochettes, puis lancez une première lecture dans le lecteur choisi. L’option **Reprendre la musique au démarrage** est activée par défaut.
5. Pour la météo, recherchez votre ville dans **Réglages → Météo**. Pour le portail, configurez votre scène Tuya dans **Réglages → Portail**.

## Tableau de bord

- Touchez l’heure pour agrandir les conditions, les extrêmes de température et l’heure du dernier relevé. La scène suit les données Open-Meteo du lieu choisi. La dernière observation reste datée en cas de perte du réseau.
- Touchez la carte musique pour l’agrandir. Une seule carte alterne entre musique et radio Internet. La pochette publiée par le lecteur anime le fond pendant la lecture. Le mouvement se fige en pause. Il ne nécessite aucun accès au micro.
- Touchez la pochette ou le titre pour ouvrir le lecteur depuis la fenêtre droite. La touche Retour permet de revenir au panneau. Android et les applications externes décident du placement final, en particulier si l’application impose le plein écran ou possède déjà une fenêtre.
- Touchez le portail pour afficher ses commandes. Le dépliage seul ne transmet aucune commande à Tuya. La confirmation est activée par défaut. L’acceptation d’une commande ne confirme pas la position du portail.
- Touchez la grille à droite du portail. Choisissez **Masquer**, touchez les icônes à griser puis **Terminé**. Recommencez sur une icône grise pour la rendre visible. Les choix sont conservés sur l’autoradio et ne désactivent aucune application.
- La bande supérieure affiche la puissance du réseau si Android la fournit. Sa longueur dépend du signal radio, pas du débit Internet. En l’absence de mesure exploitable, elle reste vide. Touchez la bande pour réafficher les commandes Android pendant huit secondes.

## Ouverture automatique

L’introduction Chevrolet Aveo est dessinée par Android. Les fenêtres Waze et RoadDeck sont mesurées pendant le démarrage. Le chargement attend leur stabilisation, le rendu du panneau, l’installation du cadre et la préparation des bandes disponibles. Une reprise musicale demandée attend le retour du lecteur. Une session en cours de chargement ne vaut pas confirmation de lecture.

Le lecteur conserve sa file et la position. La commande de reprise est ciblée une fois au démarrage du processus. Une pause volontaire est respectée lors des retours à l’accueil. Sans autorisation, sans session compatible ou en cas de refus du lecteur, les commandes restent accessibles. La confirmation du lecteur est attendue au plus douze secondes après la demande. **Annuler** permet de sortir de la préparation. Une connexion tardive de l’assistant reste détectée tant que l’accueil est ouvert.

## Construction et vérification

Utiliser JDK 17, Gradle 8.9 et Android SDK 35. La commande de compilation est `gradle :app:assembleRelease`. Les deux applications de test sont réservées à un émulateur isolé. Le paquet de navigation de test reprend l’identifiant de Waze. Ne jamais l’installer sur un appareil utilisant Waze.

Le fichier **BUILD_VERIFIE.json** identifie le code compilé et l’APK vérifiée. Le dossier **docs** conserve l’historique des essais. Les anciens aperçus statiques n’illustrent pas l’interface actuelle.
