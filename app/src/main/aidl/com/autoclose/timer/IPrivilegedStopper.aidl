package com.autoclose.timer;

interface IPrivilegedStopper {
    String forceStop(String packageName) = 1;
    void exit() = 16777114;
}
