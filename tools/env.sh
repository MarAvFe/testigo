# Source this: points the build at the local toolchain (JDK 17, Android SDK, Gradle) in ~/.local/share/android-toolchain.
T="$HOME/.local/share/android-toolchain"
export JAVA_HOME="${JAVA_HOME:-$T/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-$T/sdk}"
export PATH="$JAVA_HOME/bin:$T/gradle-8.11.1/bin:$PATH"
