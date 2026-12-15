# Rust binds the native methods by symbol and calls open via JNI by name.
-keep class dev.idev.Link {
    native <methods>;
    int open(int);
}
