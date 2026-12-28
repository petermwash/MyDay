// AGP owns Kotlin compilation. KSP generates Room's Kotlin sources alongside Compose.
plugins {
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.androidx.room) apply false
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
