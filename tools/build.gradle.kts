// Desktop debug tool: runs the very same scene builder and renderer as the phone app.
plugins { id("org.jetbrains.kotlin.jvm"); application }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
application { mainClass.set("app.drift.tools.MainKt") }
val lwjgl = "3.4.3"
dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    implementation(platform("org.lwjgl:lwjgl-bom:$lwjgl"))
    implementation("org.lwjgl:lwjgl"); implementation("org.lwjgl:lwjgl-opengles"); implementation("org.lwjgl:lwjgl-egl")
    runtimeOnly("org.lwjgl:lwjgl::natives-linux"); runtimeOnly("org.lwjgl:lwjgl-opengles::natives-linux")
}
