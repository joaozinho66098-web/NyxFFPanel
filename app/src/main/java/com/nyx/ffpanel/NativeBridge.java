package com.nyx.ffpanel;

public final class NativeBridge {
    static {
        System.loadLibrary("ffpanel");
    }

    private NativeBridge() {}

    public static native String stringFromJNI();
    public static native String status();

    public static native boolean attach(int pid);
    public static native void detach();
    public static native long moduleBase(int pid, String name);
    public static native long moduleEnd(int pid, String name);
    public static native long[] scanAob(int pid, long start, long end, String pattern);

    public static native boolean loadConfig(String configText);
    public static native boolean setFeature(String key, boolean enabled);
    public static native boolean getFeature(String key);
    public static native boolean applyPatch(String key, long address, String hexBytes);
    public static native boolean restorePatch(String key);
    public static native long addrForRva(long rva);

    public static native float readFloat(long address);
    public static native boolean writeFloat(long address, float value);
    public static native int readInt(long address);
    public static native boolean writeInt(long address, int value);

    // Returns number of targets; 6 floats per target: x, y, w, h, health, distance.
    public static native int collectEsp(float[] out, int maxTargets, int width, int height);
    public static native float[] findAimTarget(int width, int height);

    public static native void setAimbot(boolean v);
    public static native void setAimlock(boolean v);
    public static native void setEsp(boolean v);
    public static native void setNoRecoil(boolean v);
    public static native void setSpeed(boolean v);
    public static native void setAntiban(boolean v);
    public static native void setFov(int v);

    public static native boolean getAimbot();
    public static native boolean getAimlock();
    public static native boolean getEsp();
    public static native boolean getNoRecoil();
    public static native boolean getSpeed();
    public static native boolean getAntiban();
    public static native int getFov();
}
