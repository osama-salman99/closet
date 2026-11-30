package work.osmosis.closet.ai;

import java.util.List;

/** Makes one picture from words and, optionally, pictures to work from (the first is "image 1"). */
public interface PictureMaker {

    int WIDTH = 768, HEIGHT = 1024;

    /** A JPEG of {@link #WIDTH} by {@link #HEIGHT}. */
    byte[] make(String prompt, long seed, List<byte[]> images);

    /** Today's free pictures are used up; more come at midnight UTC. */
    class Spent extends RuntimeException {
        public Spent() {
            super("Cloudflare's free allowance for today is used up");
        }
    }

    /** The picture service could not be reached or refused the request. */
    class Down extends RuntimeException {
        public Down(String why) {
            super(why);
        }
    }
}
