# Verification

Use `./gradlew verifyTrainmod --offline` for routine full verification once the dependencies are cached. Keep the command literal so its approval can be reused. Gradle writes `logs/game-test.log` and `logs/game-test.xml` without shell redirection. If approval is required, request the prefix `./gradlew verifyTrainmod --offline`.

Use `./gradlew smokeTrainmod --offline` for the default graphical smoke fixture and as the approval prefix for its variants. The README documents focused GameTest runs and the other client smoke modes.
