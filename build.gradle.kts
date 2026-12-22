plugins {
    id("com.android.application") version "8.13.2" apply false
    id("org.jetbrains.kotlin.android") version "2.2.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.2.21" apply false
}

// 桌面可能开着 iCloud 同步,它会在编译目录里生成「xxx 2.class」这样的副本,导致编译失败。
// 所以把编译中间文件放到用户缓存目录,源码位置不变。
val cache = File(System.getProperty("user.home"), "Library/Caches")
if (cache.isDirectory) allprojects { layout.buildDirectory.set(File(cache, "dengxia-build/" + path.trim(':').ifEmpty { "root" })) }
