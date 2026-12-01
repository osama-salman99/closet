package work.osmosis.closet;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * closet.example.test: try outfits on a look-alike before wearing or buying them.
 *
 * <p>The owner's "twin" is an AI picture of someone with their build and looks. Each look is that same
 * picture, standing in a real-looking place, with only the clothes changed to the garments picked from
 * the wardrobe, so two looks can be compared like two photos taken a minute apart.
 */
@SpringBootApplication
@EnableScheduling
public class ClosetApplication {
    public static void main(String[] args) {
        SpringApplication.run(ClosetApplication.class, args);
    }
}
