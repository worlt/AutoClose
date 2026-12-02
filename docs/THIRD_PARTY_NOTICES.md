# 第三方许可与通知

AutoClose 原创代码使用 [GNU AGPL-3.0-only](../LICENSE)。正式安装包中使用的第三方组件仍按上游许可证分发。

| 组件 | 上游 | 许可证与通知 |
| --- | --- | --- |
| AndroidX（ViewPager2、RecyclerView、Annotation、Core 等运行时依赖） | [Android Open Source Project](https://android.googlesource.com/platform/frameworks/support/) | [Apache License 2.0](licenses/Apache-2.0.txt) |
| Shizuku API、Provider、AIDL、Shared 13.1.5 | [RikkaApps/Shizuku-API](https://github.com/RikkaApps/Shizuku-API) | [MIT，Copyright (c) 2021 RikkaW](licenses/Shizuku-API-LICENSE.txt) |
| Kotlin 标准库 2.2.10（间接依赖） | [JetBrains/Kotlin](https://github.com/JetBrains/kotlin/tree/v2.2.10) | [Apache License 2.0](licenses/Apache-2.0.txt) · [NOTICE](licenses/kotlin-NOTICE.txt) · [COPYRIGHT](licenses/kotlin-COPYRIGHT.txt) |
| JetBrains Annotations 13.0（间接依赖） | [JetBrains/java-annotations](https://github.com/JetBrains/java-annotations) | [Apache License 2.0](licenses/Apache-2.0.txt) |
| Guava ListenableFuture 1.0（间接依赖） | [Google/Guava](https://github.com/google/guava) | [Apache License 2.0](licenses/Apache-2.0.txt) |

运行 `gradlew :app:dependencies --configuration releaseRuntimeClasspath` 可查看完整运行时依赖树。JUnit 是测试依赖，不随正式 APK 分发。
