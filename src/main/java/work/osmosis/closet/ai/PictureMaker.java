package work.osmosis.closet.ai;

import java.util.List;

/** Makes one picture from words and, optionally, pictures to work from (the first is "image 1"). */
public interface PictureMaker {

    int WIDTH = 768, HEIGHT = 1024;

    /** A JPEG of {@code width} by {@code height}. */
    byte[] make(String prompt, long seed, List<byte[]> images, int width, int height);

    /** A JPEG the size of a look: {@link #WIDTH} by {@link #HEIGHT}. */
    default byte[] make(String prompt, long seed, List<byte[]> images) {
        return make(prompt, seed, images, WIDTH, HEIGHT);
    }

    /** Cloudflare says the free pictures are used up: today's are gone, or the new day's have not arrived yet. */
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
