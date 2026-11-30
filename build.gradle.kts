// 顶层构建文件
plugins {
    id("com.android.application") version "8.5.2" apply false
    id("org.jetbrains.kotlin.android") version "2.0.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.0" apply false
    id("org.jetbrains.kotlin.kapt") version "2.0.0" apply false
}

tasks.register("quickCheck") {
    group = "verification"
    description = "快速回归：编译并运行 debug 单元测试"
    dependsOn(":app:testDebugUnitTest")
}

tasks.register("devInstall") {
    group = "development"
    description = "构建 debug 包并安装到已连接设备"
    dependsOn(":app:installDebug")
}
