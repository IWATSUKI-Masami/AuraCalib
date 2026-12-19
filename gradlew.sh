#!/usr/bin/env bash
# Runs Gradle with the JDK and Gradle bundled with Unity 6000.6.11f1 (no Android Studio needed).
U="/c/Program Files/Unity/Hub/Editor/6000.6.11f1/Editor/Data/PlaybackEngines/AndroidPlayer"
export JAVA_HOME="$U/OpenJDK"
exec "$JAVA_HOME/bin/java" -cp "$U/Tools/gradle/lib/gradle-launcher-9.3.1.jar" org.gradle.launcher.GradleMain --console=plain "$@"
