package com.etherstories.ecosui.client;

/** Monotonic, frame-rate-independent animation primitives. */
final class Motion {
    static double progress(long start, long now, int ms) {
        return ms <= 0 ? 1 : clamp((now-start)/(ms*1_000_000.0));
    }
    static double ease(double t) { return 1-Math.pow(1-clamp(t),3); }
    static double approach(double current,double target,double dt,int ms) {
        if (ms <= 0 || Math.abs(current-target)<0.05) return target;
        return target+(current-target)*Math.exp(-4*Math.max(0,dt)/ms);
    }
    static double clamp(double t) { return Math.max(0,Math.min(1,t)); }
    static int mix(int a,int b,double t) {
        t=clamp(t);
        int out=0;
        for (int shift=0;shift<=24;shift+=8) {
            int v=(int)Math.round(((a>>>shift)&255)*(1-t)+((b>>>shift)&255)*t);
            out|=v<<shift;
        }
        return out;
    }
    private Motion() {}
}
