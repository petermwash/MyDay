// AGP provides Kotlin compilation. Only Compose needs a separate Kotlin plugin.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.dokka) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
