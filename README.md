# Télécommande pédagogique — prototype HID 0.1.0

Profil : Les Chroniques d’un inconnu. Android 9+ (API 28). Bluetooth HID Device natif ; aucun serveur, aucune permission Internet. Interface verticale inspirée des blocs de la maquette. Les boutons RPG et la jauge sont volontairement inactifs ; seul H est transmis. Aucune modification du RPG.

## Compiler sur GitHub (sans Android Studio)
1. Créer un dépôt vide `telecommande-pedagogique` (public ou privé selon préférence ; vérifier les quotas Actions du compte). Ne pas publier de données élèves ni de clés privées.
2. Extraire le ZIP. Envoyer **le contenu** à la racine du dépôt via Add file > Upload files > Commit changes, en conservant les dossiers. Ne pas envoyer le ZIP seul.
3. Vérifier la présence de `.github/workflows/compilation-android.yml`. Si le dossier caché n'a pas été transféré, Add file > Create new file, nom exact `.github/workflows/compilation-android.yml`, coller le contenu du workflow fourni, Commit changes.
4. Actions > Compilation Android > Run workflow > main > Run workflow. Attendre la fin du run sur GitHub. Si échec, ouvrir le job build et transmettre le premier message d'erreur.
5. Lorsque le run est vert, ouvrir ce run et télécharger l'artefact `Telecommande-HID-0.1.0-APK`. Extraire l'APK du ZIP de l'artefact.
6. Transférer `app-debug.apk` au téléphone, l'ouvrir dans Fichiers et autoriser temporairement l'installation depuis cette source dans Android, si demandé. Désactiver cette autorisation après installation. Pas de compte ni d'Internet à l'usage.

Le workflow utilise Java 17, Gradle 8.9 et SDK 35. Sans wrapper binaire, Gradle est fourni par GitHub Actions. Pour Android Studio, ouvrir le dossier contenant settings.gradle.kts, sélectionner Gradle 8.9 comme distribution si nécessaire. L'APK de diagnostic est signé par une clé debug du runner, potentiellement différente à chaque compilation. Pour une mise à jour du prototype, désinstaller l'ancien APK si Android refuse la signature ; aucune sauvegarde de jeu dans cette application. Une clé de signature stable privée sera nécessaire pour les futures mises à jour sans désinstallation.

## Essai sur le matériel réel
- Fermer l'ancienne application de clavier HID (un seul enregistrement HID simultané). Sur Windows, ouvrir `diagnostic.html` localement dans Chrome ou Edge, cliquer dans la page. Fermer le RPG pendant le test.
- Sur Android, ouvrir la télécommande, autoriser les appareils à proximité et activer Bluetooth. Attendre « HID prêt ». Choisir le PC déjà associé, puis Connecter. Si nécessaire, activer la visibilité avec « Associer un ordinateur dans Windows » et ajouter le téléphone dans Paramètres > Bluetooth et appareils > Ajouter un appareil > Bluetooth. Revenir dans l'app, actualiser et connecter. Si le PC conserve un ancien profil HID, oublier puis réassocier les appareils (attention : peut nécessiter de reconfigurer QCMcam).
- Attendre « Connecté : … ». Appuyer une fois sur H. La page doit montrer un keydown KeyH et un keyup KeyH, compteur +1, aucun repeat. Tester 5 appuis espacés, un double appui rapide, une déconnexion, reconnexion, puis Wi-Fi et données mobiles désactivés avec Bluetooth conservé. Ne jamais tester avec une zone sensible au clavier (mot de passe, autre logiciel).
- Garder l'app visible ; elle désenregistre le profil HID lorsqu'elle passe en arrière-plan. Aucun rejeu automatique de touche. Android peut accepter un rapport sans que le navigateur ne le reçoive ; seule la page de diagnostic confirme la réception. La touche H n'est pas une commande du futur RPG.
- Si problème, transmettre la capture du statut Android et du journal HTML, sans données personnelles. Ne pas avancer vers l'intégration sans réussite confirmée.

## Limites / bilan
Sources préparées et contrôlées statiquement ; pas de SDK Android disponible dans l'environnement de création, APK non compilé ici, pas de test réel Android ou Windows. La compilation GitHub et la réception HID restent à confirmer. L'interface est un aperçu d'après les descriptions, non une reproduction pixel à pixel vérifiée de la maquette. Le protocole de jeu et la saisie effective des effectifs restent à réaliser après validation du diagnostic. La version HTML V0.4.9 n'est pas fournie dans ce dossier.
