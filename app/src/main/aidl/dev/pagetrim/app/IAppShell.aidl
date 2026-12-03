package dev.pagetrim.app;

interface IAppShell {
    void destroy() = 16777114;
    String memory(String packageName, int uid) = 1;
    String requestBackgroundExit(String packageName, int uid) = 2;
    String measure(String packageName, int uid, long version, String operation) = 3;
}
