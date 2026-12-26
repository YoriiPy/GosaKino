plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.gasan.gosakino"
    compileSdk = 35
    buildToolsVersion = "35.0.1"

    defaultConfig {
        // Отдельный applicationId: TV-версия ставится рядом с телефонной, не затирая её.
        applicationId = "com.gasan.gosakino.tv"
        // Android TV 5.0+ (API 21): старые приставки и телевизоры не отсекаем.
        // Розовое свечение Glow системно работает с API 28, ниже — рамка + масштаб.
        minSdk = 21
        targetSdk = 35
        versionCode = 8
        versionName = "1.1.6"

        // Пусто = пустой каталог (тайтлы добавляются через бота на сервер).
        // Свой сервер (тот же JSON, что у телефона):
        // -PgosakinoCatalogUrl=https://example.com/api/catalog
        val catalogUrl = (project.findProperty("gosakinoCatalogUrl") as String?) ?: ""
        buildConfigField("String", "CATALOG_URL", "\"$catalogUrl\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.foundation)
    // Только core-иконки, без extended: APK легче, старт на слабых приставках быстрее.
    implementation(libs.androidx.compose.material.icons.core)
    implementation(libs.androidx.compose.material3)
    // Compose for TV: фокус, масштаб, рамка и розовое свечение из коробки.
    implementation(libs.androidx.tv.material)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.exoplayer.hls)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.datastore.preferences)
    // QR-код входа через бота (только core, без android-integration: рисуем сами).
    implementation(libs.google.zxing.core)
    testImplementation(libs.junit)
}
