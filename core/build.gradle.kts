plugins {
    id("org.jetbrains.kotlin.jvm")
    application
}
java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11) } }
// 开发用工具(批量兼容测试、把版面画成图片)放在单独的源码集,不会进入应用
sourceSets { create("bench") { compileClasspath += sourceSets["main"].output; runtimeClasspath += sourceSets["main"].output } }
configurations["benchImplementation"].extendsFrom(configurations["implementation"])
dependencies { testImplementation(kotlin("test")) }
tasks.test { useJUnitPlatform(); maxHeapSize = "2g" }
tasks.register<JavaExec>("bench") {
    classpath = sourceSets["bench"].runtimeClasspath
    mainClass.set("app.dengxia.bench.BenchKt")
    maxHeapSize = (project.findProperty("benchHeap") as String?) ?: "3g"
    (project.findProperty("benchArgs") as String?)?.let { args = it.split("|") }
    jvmArgs("-Djava.awt.headless=true", "-Dfile.encoding=UTF-8")
}
application { mainClass.set("app.dengxia.bench.BenchKt") }
