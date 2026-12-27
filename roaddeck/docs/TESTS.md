# RoadDeck 0.5.6 · Vérification du 27 décembre 2026

[Compilation et essais Android](https://github.com/Gforcx/Fusionapp/actions/runs/52153420594) du commit `87c947608f07bd5f9792dad8662484fd32bf7add`.

La compilation et les deux tâches Android ont réussi. Les essais comprennent 10 tests unitaires Java, 229 assertions JavaScript sur une interface simulée et 21 essais instrumentés sur émulateur Android 10. Les vérifications Android 16 portent sur la connexion du service.

## Ce que les essais couvrent

- Ouverture de deux fenêtres en paysage, conservation du panneau et premier rendu de la barre supérieure. L’introduction est repérée sur 36 des 36 captures retenues pendant la séquence de démarrage. Il s’agit d’un échantillonnage.
- Activation du clavier dans l’émulateur. Saisie de « aveo » dans le champ de navigation de test. Vérification des dimensions de la carte, de la position des touches et de la fermeture par la recherche et la touche Retour.
- Reprise avec un lecteur silencieux en l’absence de session et avec une file mise en pause. Chargement de la pochette, changement de lecteur, affichage de la bibliothèque, ouverture d’une playlist et recherche auprès d’un service Android de test.
- Changement de thème, retour au thème d’origine et injection de vitesses simulées pour observer la couleur du panneau. Géométrie routière simulée, incertitude, changements de direction, voies en travaux, croisements et absence de limite exploitable.
- Images radio de test sans flux réseau et calcul du spectre sur des signaux synthétiques. Aucun enregistrement de musique.

## Limites des vérifications

Une application de test remplace Waze et un lecteur silencieux remplace les applications de streaming sur l’émulateur. L’autoradio physique, ses redémarrages, le GPS en circulation, les données routières en direct, le son réel, les stations en direct, Waze, les comptes de streaming et le portail réel restent à vérifier séparément. Aucune commande Tuya n’a été envoyée.

La variante instrumentée et la version de distribution proviennent du même commit. L’APK distribuée est alignée et signée en privé. La signature et les fichiers de l’interface ont été vérifiés. Les applications de test sont absentes de l’APK distribuée. Les captures et les rapports détaillés sont dans le dossier privé de vérification.
