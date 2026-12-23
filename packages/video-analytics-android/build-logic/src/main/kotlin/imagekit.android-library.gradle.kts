plugins {
    id("com.android.library")
}

android {
    compileSdk = catalogVersion("compileSdk").toInt()
    defaultConfig {
        minSdk = catalogVersion("minSdk").toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

configureKotlinCompat()

// Java 8 is deliberate (see KotlinCompat.kt); only BuildConfig.java goes through javac.
tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Xlint:-options")
}
