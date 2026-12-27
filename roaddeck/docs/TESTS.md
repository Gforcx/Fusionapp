# RoadDeck 0.5.5 · Vérification du 27 décembre 2026

[Compilation et essais Android](https://github.com/Gforcx/Fusionapp/actions/runs/52111004303) du commit 36059e1f6f34bbd684f6eff56d1ce7a6625d12a8.

Sur émulateur Android 10, 16 tests instrumentés ont réussi. L’essai couvre les fenêtres en paysage, le démarrage automatique, le retour après une connexion tardive du service, le premier rendu du panneau, les bandes système, la jauge et la manipulation tactile des cartes et du tiroir. Les captures montrent des données d’essai, dont une météo enregistrée pour le test.

Une application de navigation distincte remplace Waze et un lecteur silencieux fournit une session Android et une pochette de test. L’essai contrôle les fenêtres réelles du système, le champ de recherche du lecteur à droite, le retour au tableau de bord et le maintien de la navigation à gauche. Le lecteur est déjà ouvert au premier essai. Après la touche Retour, il est rouvert. Une vérification distincte couvre la reprise sans session musicale active. Le test différencie la mise en mémoire tampon et le signal de lecture en cours.

L’essai Android 16 porte sur la connexion du service, sans lancement de Waze. Les essais instrumentés utilisent la variante de débogage. La version distribuée provient du même commit et a été alignée, signée en privé et vérifiée avec apksigner. Elle ne contient aucune application de test.

L’autoradio physique, ses arrêts et redémarrages, Waze, les comptes de streaming et le portail réel n’ont pas été testés. Aucun ordre réel d’ouverture du portail n’a été envoyé.
