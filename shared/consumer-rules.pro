# JNA accesses its classes and the generated UniFFI bindings reflectively.
-keep class com.sun.jna.** { *; }
-keep class dev.rimeissner.motte.leansphincs.ffi.** { *; }
