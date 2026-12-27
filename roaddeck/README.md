# RoadDeck 0.5.6 pour Chevrolet Aveo

RoadDeck est une application d’accueil Android en paysage. La cible principale est un autoradio Android 10 qui prend en charge l’écran partagé. La version 12 conserve le paquet `fr.roaddeck.launcher` et la signature de la version 11.

## Première ouverture

1. Installez la mise à jour sur la version précédente. Conservez les données de l’application.
2. À l’arrêt, ouvrez Waze au moins une fois pour finir son installation. Dans **Réglages → Général**, choisissez RoadDeck comme application d’accueil pour que le système puisse le lancer au démarrage.
3. Dans **Réglages → Waze**, laissez **Ouvrir Waze au démarrage** coché. Si Android demande l’activation de l’assistant d’écran partagé, ouvrez ses réglages d’accessibilité. Une autorisation encore enregistrée est réutilisée lors de la reconnexion du service. Android reste maître de cette autorisation.
4. Dans **Réglages → Musique**, choisissez un lecteur, autorisez l’accès aux notifications si vous souhaitez utiliser les commandes et les pochettes, puis lancez une première lecture dans le lecteur choisi. L’option **Reprendre la musique au démarrage** est activée par défaut.
5. Pour la météo, recherchez votre ville dans **Réglages → Météo**. Pour le portail, configurez votre scène Tuya dans **Réglages → Portail**.

## Tableau de bord

- Touchez l’heure pour agrandir les conditions, les extrêmes de température et l’heure du dernier relevé. La scène suit les données Open-Meteo du lieu choisi. La dernière observation reste datée en cas de perte du réseau.
- Touchez la carte musique pour l’agrandir. Une seule carte alterne entre musique et radio Internet. Retouchez l’onglet **Musique** pour changer de lecteur. La loupe ouvre **Recherche et playlists**. Les dossiers, les recommandations et les titres visibles dépendent du service de bibliothèque que le lecteur autorise. Si le catalogue ou la recherche reste privé, ouvrez le lecteur avec le bouton en bas de la liste.
- Touchez la pochette ou le titre pour ouvrir le lecteur depuis la fenêtre droite. La touche Retour permet de revenir au panneau. Android et les applications externes décident du placement final, en particulier si l’application impose le plein écran ou possède déjà une fenêtre.
- Touchez le portail pour afficher ses commandes. Le dépliage seul ne transmet aucune commande à Tuya. La confirmation est activée par défaut. L’acceptation d’une commande ne confirme pas la position du portail.
- Touchez la grille à droite du portail. Choisissez **Masquer**, touchez les icônes à griser puis **Terminé**. Recommencez sur une icône grise pour la rendre visible. Les choix sont conservés sur l’autoradio et ne désactivent aucune application.
- La bande supérieure réserve le coin droit à la puissance du réseau et le centre à une animation musicale. Touchez la bande pour réafficher les commandes Android pendant huit secondes.
- La radio présente l’image du titre quand elle est transmise dans le flux. Le logo de la station prend le relais quand il est disponible. Une station sans illustration utilise le visuel de secours.

## Options à régler à l’arrêt

- **Réglages → Interface** donne accès à six thèmes et à la création de seize palettes personnelles. Personnalisez les sept couleurs, le nom et l’intensité du mouvement de la pochette. Un contrôle de contraste évite les combinaisons les moins lisibles.
- **Réglages → Interface → Activer l’alerte visuelle** demande l’accord du conducteur et la position précise. La teinte rouge du panneau de droite pulse doucement, sans son ni vibration. Les panneaux routiers priment toujours. La détection repose sur le GPS de l’appareil et une limite explicite de la voie dans OpenStreetMap. Les données peuvent manquer ou être erronées. Une incertitude sur la route, une mesure trop ancienne ou une limite conditionnelle empêchent le déclenchement. Deux mesures cohérentes au-dessus de la limite, après prise en compte de l’incertitude de vitesse, sont nécessaires. Le thème revient à la normale quand le dépassement cesse.
- La position précise et la vitesse restent sur l’appareil. Une zone approximative est transmise à overpass.private.coffee pour obtenir les tronçons routiers quand l’option est active et le panneau visible. Le chargement dépend du réseau. Les données sont conservées en mémoire au maximum quinze minutes. Données © contributeurs [OpenStreetMap](https://www.openstreetmap.org/copyright), sous licence ODbL.
- **Réglages → Musique → Activer le spectre audio** demande l’autorisation Android Microphone pour analyser la sortie audio avec Visualizer. RoadDeck ne conserve aucun son. Le mouvement du spectre et de la pochette peut alors suivre les basses. Sans autorisation ou en cas d’incompatibilité de l’appareil, une animation simple suit l’état de lecture.
- **Réglages → Waze → Activer le clavier**, puis **Choisir le clavier → RoadDeck AZERTY**. Il remplace temporairement le panneau de droite pendant la saisie ordinaire d’une destination dans Waze en écran partagé. Appuyez sur **Chercher** ou sur Retour pour le fermer. Le clavier ne stocke aucune saisie. Dans les autres applications ou les champs non compatibles, il demande le retour au clavier précédent. Android peut ensuite demander de choisir à nouveau RoadDeck AZERTY.

## Ouverture automatique

L’introduction Chevrolet Aveo est dessinée par Android. Les fenêtres Waze et RoadDeck sont mesurées pendant le démarrage. Le chargement attend leur stabilisation, le rendu du panneau, l’installation du cadre et la préparation des bandes disponibles. Une reprise musicale demandée attend le retour du lecteur. Une session en cours de chargement ne vaut pas confirmation de lecture.

Le lecteur conserve sa file et la position. RoadDeck mémorise le lecteur utilisé. Il essaie de rétablir sa session et de reprendre la lecture au démarrage, avec de nouvelles tentatives si le lecteur est encore en cours de chargement. Une pause volontaire est respectée lors des retours à l’accueil. Sans autorisation, sans session compatible ou en cas de refus du lecteur, les commandes restent accessibles. Un délai de secours évite que l’introduction reste bloquée si la lecture ne démarre pas. **Annuler** permet de sortir de la préparation. Une connexion tardive de l’assistant reste détectée tant que l’accueil est ouvert.

## Construction et vérification

Utiliser JDK 17, Gradle 8.9 et Android SDK 35. La commande de compilation est `gradle :app:assembleRelease`. Les deux applications de test sont réservées à un émulateur isolé. Le paquet de navigation de test reprend l’identifiant de Waze. Ne jamais l’installer sur un appareil utilisant Waze.

Le fichier **BUILD_VERIFIE.json** identifie le code compilé et l’APK vérifiée. Le dossier **docs** conserve l’historique des essais. Les anciens aperçus statiques n’illustrent pas l’interface actuelle.
