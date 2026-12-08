import java.util.Base64

// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.google.devtools.ksp) apply false
}

fun ensureDebugKeystore(rootDirFile: java.io.File) {
    val debugKeystoreFile = java.io.File(rootDirFile, "debug.keystore")
    val debugKeystoreBase64File = java.io.File(rootDirFile, "debug.keystore.base64")
    val userAndroidKeystore = java.io.File(System.getProperty("user.home"), ".android/debug.keystore")
    if (!debugKeystoreFile.exists()) {
        runCatching {
            if (debugKeystoreBase64File.exists()) {
                val base64Content = debugKeystoreBase64File.readText().replace("\\s+".toRegex(), "")
                debugKeystoreFile.writeBytes(Base64.getDecoder().decode(base64Content))
            } else if (userAndroidKeystore.exists()) {
                userAndroidKeystore.copyTo(debugKeystoreFile, overwrite = false)
            }
        }
    }
}

ensureDebugKeystore(rootProject.projectDir)

subprojects {
    val rootDirFile = rootProject.projectDir
    tasks.matching {
        it.name == "preBuild" ||
            it.name.startsWith("validateSigning") ||
            it.name.contains("BuildConfig")
    }.configureEach {
        doFirst {
            ensureDebugKeystore(rootDirFile)
        }
    }
}
