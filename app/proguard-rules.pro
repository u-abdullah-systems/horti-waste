# Keep Room entities and data models used across database and state layers
-keep class com.example.data.model.** { *; }
-keep class com.example.data.sync.CloudSyncStatus { *; }
-keep class com.example.data.sync.DeviceApprovalState { *; }
-keep class com.example.data.sync.DeviceApprovalStatus { *; }

# Keep stack trace line numbers for crash diagnostics
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Suppress harmless optional warnings from Firebase/gRPC transitive dependencies
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
