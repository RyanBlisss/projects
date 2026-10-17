#!/bin/zsh
# Starts the local Flatline test server on Java 25 (required by Minecraft 26.x).
cd "${0:A:h}"
exec /Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home/bin/java -Xms1G -Xmx2G -jar paper-26.3-203.jar --nogui
