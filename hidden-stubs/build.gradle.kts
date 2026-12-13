plugins {
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

val androidHome =
    System.getenv("ANDROID_HOME")
        ?: System.getenv("ANDROID_SDK_ROOT")
        ?: error("ANDROID_HOME or ANDROID_SDK_ROOT must be set to compile hidden-stubs")

val platformJar =
    listOf(
        file("$androidHome/platforms/android-37.0/android.jar"),
        file("$androidHome/platforms/android-37/android.jar"),
    ).firstOrNull { it.exists() }
        ?: error("Could not locate android-37 android.jar under $androidHome/platforms")

dependencies {
    compileOnly(files(platformJar))
}
