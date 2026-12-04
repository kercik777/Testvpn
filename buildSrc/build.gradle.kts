plugins {
    `java-gradle-plugin`
    `kotlin-dsl`
}

apply(from = "../repositories.gradle.kts")

dependencies {
    // Gradle Plugins
    implementation("com.android.tools.build:gradle:8.8.1")
    implementation("org.jetbrains.kotlin:kotlin-gradle-plugin:2.0.21")
    // MyAppVPN shell (Compose UI in :app and :keygen) applies org.jetbrains.kotlin.plugin.compose from this classpath.
    implementation("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.0.21")
}
