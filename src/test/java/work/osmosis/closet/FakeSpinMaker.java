package work.osmosis.closet;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import work.osmosis.closet.ai.SpinMaker;

/** Stands in for Google's video model: answers a few bytes that begin like an MP4, when the test lets it. */
public class FakeSpinMaker implements SpinMaker {

    public record Asked(byte[] start, String prompt) {
    }

    public final List<Asked> asked = new ArrayList<>();
    public boolean ready = true;
    /** null: answer a clip; otherwise thrown instead. */
    public RuntimeException refuse;
    /** Set by a test that wants the clip to stay "being made" until it says so. */
    public CountDownLatch hold;

    public static final byte[] CLIP = clip(4000);

    static byte[] clip(int size) {
        byte[] b = new byte[size];
        byte[] head = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm'};
        System.arraycopy(head, 0, b, 0, head.length);
        for (int i = head.length; i < size; i++) {
            b[i] = (byte) (i % 251);
        }
        return b;
    }

    @Override
    public boolean ready() {
        return ready;
    }

    @Override
    public byte[] make(byte[] startJpeg, String prompt) {
        synchronized (this) {
            asked.add(new Asked(startJpeg, prompt));
        }
        if (hold != null) {
            try {
                hold.await(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        if (refuse != null) {
            throw refuse;
        }
        return CLIP;
    }

    public synchronized void reset() {
        asked.clear();
        ready = true;
        refuse = null;
        hold = null;
    }

    @TestConfiguration
    public static class Config {
        @Bean
        @Primary
        FakeSpinMaker fakeSpinMaker() {
            return new FakeSpinMaker();
        }
    }
}
