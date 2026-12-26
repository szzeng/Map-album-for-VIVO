package io.github.szzeng.mapalbum;

public final class GalleryReadGateTest {
    private static void check(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args){
        GalleryReadGate gate=new GalleryReadGate();
        check(!gate.blocked());
        gate.prepare();
        gate.scopeVerified(); // A repository callback during preparation must not restart reads.
        check(gate.blocked());
        gate.prepare(); // A second click replaces the current selection.
        check(gate.blocked());
        gate.paused();
        check(gate.blocked());
        gate.scopeVerified();
        check(!gate.blocked());
        gate.prepare();
        gate.cancel(); // Sort, close, or a failed viewer launch.
        check(!gate.blocked());
        gate.paused();
        gate.scopeVerified();
        check(!gate.blocked());
        System.out.println("GalleryReadGateTest passed");
    }
}
