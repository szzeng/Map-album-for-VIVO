package io.github.szzeng.mapalbum;

/** Holds background gallery reads until viewer return and scope verification. */
final class GalleryReadGate {
    private enum State { IDLE, PREPARING, VERIFYING }
    private State state=State.IDLE;
    void prepare(){state=State.PREPARING;}
    void paused(){if(state!=State.IDLE)state=State.VERIFYING;}
    void scopeVerified(){if(state==State.VERIFYING)state=State.IDLE;}
    void cancel(){state=State.IDLE;}
    boolean blocked(){return state!=State.IDLE;}
}
