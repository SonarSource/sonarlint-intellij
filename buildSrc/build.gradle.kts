// Build logic shared by the build scripts. Plain Java, so it needs no plugin from a remote repository.
plugins {
    java
}

dependencies {
    implementation(gradleApi())
}
