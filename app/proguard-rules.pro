# sherpa-onnx 的原生库按名字反射读取配置类的字段、回调 GeneratedAudio 的构造函数，不能混淆或删掉。
-keep class com.k2fsa.sherpa.onnx.** { *; }

# MediaPipe 的 LLM 推理：原生库按名字回调 Java 类（结果监听、配置），不能混淆或删掉。
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**
-dontwarn com.google.auto.value.**

# 闪退记录（CrashLog）里的堆栈要带行号：配合打包时生成的 mapping.txt 才查得到出错的那一行。
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# jsoup 可以换用 re2j 的正则，灵阅不带它。
-dontwarn com.google.re2j.**

# 书源脚本：Rhino 按名字找自己的类，脚本按名字调用网页元素的方法，都不能改名或删掉。桌面才有的部分不带。
-keep class !org.mozilla.javascript.tools.**,org.mozilla.javascript.** { *; }
-keep class org.jsoup.nodes.** { public *; }
-keep class org.jsoup.select.Elements { public *; }
-keep class org.jsoup.select.Nodes { public *; }
-dontwarn java.beans.**
-dontwarn javax.lang.model.**
-dontwarn org.mozilla.javascript.tools.**
