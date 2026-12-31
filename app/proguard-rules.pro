# 保留行号信息，便于崩溃日志定位
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# 保留注解（部分 androidx 组件依赖运行时注解）
-keepattributes *Annotation*

# 各库自带 consumer 规则，这里仅压制无害告警
-dontwarn okhttp3.**
-dontwarn org.conscrypt.**
-dontwarn kotlinx.coroutines.**
-dontwarn androidx.media3.**
