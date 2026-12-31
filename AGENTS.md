# Verification

Use `./gradlew verifyTrainmod --offline` for routine full verification once the dependencies are cached. Keep the command literal so its approval can be reused. Gradle writes `logs/game-test.log` and `logs/game-test.xml` without shell redirection. If approval is required, request the prefix `./gradlew verifyTrainmod --offline`.

Use `./gradlew smokeTrainmod --offline` for the default graphical smoke fixture and as the approval prefix for its variants. The README documents focused GameTest runs and the other client smoke modes.

# Release branch feature parity

Keep `neoforge-26.3` and `neoforge-26.4.1` at feature parity. For each feature, bug fix, API change, or related test, apply equivalent changes to both release branches in the same task. Use the existing worktrees and keep the commit split aligned across branches. Adapt Minecraft and NeoForge API calls for each version. Run the applicable verification in both worktrees and report any branch that remains incomplete.
