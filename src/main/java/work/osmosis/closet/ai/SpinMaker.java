package work.osmosis.closet.ai;

/** Makes the short clip of a look turning round once: a video model given the look's picture and a few words. */
public interface SpinMaker {

    /** Whether clips can be made at all (the key is on the server). */
    boolean ready();

    /** An MP4 clip, upright (9:16), that starts and ends on the picture given. Takes about half a minute. */
    byte[] make(byte[] startJpeg, String prompt);

    /** The service said no, and trying again will not help by itself (no credit left, the picture refused). */
    final class Refused extends RuntimeException {
        public Refused(String why) {
            super(why);
        }
    }

    /** The service did not answer, or answered something that is not a clip: worth another try later. */
    final class Down extends RuntimeException {
        public Down(String why) {
            super(why);
        }
    }
}
