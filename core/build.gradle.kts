plugins { id("org.jetbrains.kotlin.jvm") }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
dependencies {
    // Same Java API on desktop and Android; each side brings its own runtime.
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.32.0")
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
}
