# Правила R8 для Libra Music. Обычно хватает правил внутри самих библиотек.
# Классы, которых нет на Android (необязательные зависимости Ktor и OkHttp)
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
