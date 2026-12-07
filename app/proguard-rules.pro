# Preserve the existing model/SQL compatibility keep scope after package consolidation.
-keep class com.kireibox.data.Game { *; }
-keep class com.kireibox.data.EngineType { *; }
-keep class com.kireibox.data.SupportedEngines { *; }
-keep class com.kireibox.data.ApiService { *; }
-keepclassmembers,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-keep class com.kireibox.data.GameLibraryOrdering** { *; }
-keep class com.kireibox.data.GameMapper** { *; }
-keep class com.kireibox.data.GameRepository** { *; }
-keep class com.kireibox.data.GameSearchIndex** { *; }
-keep class com.kireibox.data.MetadataRepository** { *; }
-keep class com.kireibox.data.PlaySessionRepository** { *; }
-keep class com.kireibox.data.ScanImportClassification** { *; }
-keep class com.kireibox.data.ScanImportVisibilityPolicy** { *; }
-keep class com.kireibox.data.ScanImportSummary** { *; }
-keep class com.kireibox.data.ScanPrunePolicy** { *; }
-keep class com.kireibox.data.YukiCoreFacade** { *; }
-keep class com.kireibox.data.YukiDatabaseHelper** { *; }
-keep class com.kireibox.data.GameBackupCodec** { *; }
-keep class com.kireibox.data.GameIdentityKey** { *; }

-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
