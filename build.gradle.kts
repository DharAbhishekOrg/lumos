/*
 * Lumos - build / Root build script: plugins shared by sibling modules.
 * Author: dhar.abhishek.email@gmail.com
 * Implements: TRS-CICD-001
 * ADRs: -
 * Threading: any
 * Notes: Spotless registers a shared build service. Applied in three sibling
 * modules (:protocol-java, :protocol-conformance and, with -PlumosAndroid=true,
 * :app), each module would load the plugin in its own class loader and Gradle
 * refuses to share the service between them. Declaring it here with
 * `apply false` loads it once, in the root class loader every module inherits.
 * Nothing is applied to the root project itself.
 */

plugins {
    alias(libs.plugins.spotless) apply false
}
