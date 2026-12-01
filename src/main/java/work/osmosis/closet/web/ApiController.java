package work.osmosis.closet.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.closet.Pictures;
import work.osmosis.closet.ShopLink;
import work.osmosis.closet.Spins;
import work.osmosis.closet.Studio;
import work.osmosis.closet.ai.Allowance;
import work.osmosis.closet.domain.Garment;
import work.osmosis.closet.domain.GarmentRepository;
import work.osmosis.closet.domain.Look;
import work.osmosis.closet.domain.LookRepository;
import work.osmosis.closet.domain.Place;
import work.osmosis.closet.domain.PlaceRepository;
import work.osmosis.closet.domain.TwinPicture;
import work.osmosis.closet.domain.TwinPictureRepository;

/**
 * What the page reads and changes. Every change answers with everything, so the page simply redraws from
 * what the server now holds. Making pictures and changing anything needs closet:edit; looking needs closet:view.
 */
@RestController
@RequiresPrivilege("closet:edit")
public class ApiController {

    private final Studio studio;
    private final Pictures pictures;
    private final Allowance allowance;
    private final TwinPictureRepository twins;
    private final PlaceRepository places;
    private final GarmentRepository garments;
    private final LookRepository looks;
    private final Spins spins;
    private final ShopLink shopLink;

    public ApiController(Studio studio, Pictures pictures, Allowance allowance, TwinPictureRepository twins,
            PlaceRepository places, GarmentRepository garments, LookRepository looks, Spins spins, ShopLink shopLink) {
        this.spins = spins;
        this.shopLink = shopLink;
        this.studio = studio;
        this.pictures = pictures;
        this.allowance = allowance;
        this.twins = twins;
        this.places = places;
        this.garments = garments;
        this.looks = looks;
    }

    @GetMapping("/api/closet")
    @RequiresPrivilege("closet:view")
    public Map<String, Object> closet() {
        return state(null);
    }

    /** The page's token for changes, as the fleet's pages ask for it. */
    @GetMapping("/api/csrf")
    @RequiresPrivilege("closet:*")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("headerName", token.getHeaderName(), "token", token.getToken());
    }

    public record Wear(Long place, Long top, Long bottom, Long shoes, Long coat) {
    }

    /** Makes the look (or finds it already made) and says which one it is, with everything else. */
    @PostMapping("/api/looks")
    public Map<String, Object> wear(@RequestBody Wear w) {
        Look look = studio.wear(w.place(), w.top(), w.bottom(), w.shoes(), w.coat());
        return state(look.getId());
    }

    @DeleteMapping("/api/looks/{id}")
    public Map<String, Object> forget(@PathVariable long id) {
        looks.findById(id).ifPresent(look -> {
            looks.delete(look);
            pictures.delete(look.getFile());
            pictures.delete(look.getSpin());
        });
        return state(null);
    }

    /** Starts the clip of this look turning round (paid, so the page has asked first). It arrives in a later answer. */
    @PostMapping("/api/looks/{id}/spin")
    public Map<String, Object> spin(@PathVariable long id) {
        spins.start(id);
        return state(null);
    }

    /** A new piece from a photo of it. Answers which piece it became ("added"), with everything else. */
    @PostMapping(path = "/api/garments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> addGarment(@RequestParam("photo") MultipartFile photo, @RequestParam String slot,
            @RequestParam String name, @RequestParam String state, @RequestParam(required = false) String price,
            @RequestParam(required = false) String url, @RequestParam(required = false) String shop) throws java.io.IOException {
        if (!Garment.SLOTS.contains(slot)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Say where it is worn.");
        }
        Garment g = studio.addGarment(slot, name(name), oneOfStates(state), price(price), link(url), shop(shop), photo.getBytes());
        Map<String, Object> out = state(null);
        out.put("added", g.getId());
        return out;
    }

    public record Link(String url) {
    }

    /** What a shop's page says about a piece (name, price, shop, photo), to fill in the add sheet. Nothing is kept. */
    @PostMapping("/api/link")
    public Map<String, Object> readLink(@RequestBody Link body) {
        String url = link(body == null ? null : body.url());
        if (url == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Paste the link to the piece in the shop.");
        }
        ShopLink.Found found = shopLink.read(url);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("name", found.name());
        out.put("price", found.price());
        out.put("shop", found.shop());
        out.put("photo", found.photo() == null ? null : "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(found.photo()));
        return out;
    }

    private static String shop(String shop) {
        if (shop == null || shop.isBlank()) {
            return null;
        }
        String s = shop.strip();
        return s.length() > 80 ? s.substring(0, 80).strip() : s;
    }

    /** Left out (null): unchanged. Price and link: empty clears them. */
    public record Edit(String name, String state, String price, String url, String words) {
    }

    @PatchMapping("/api/garments/{id}")
    public Map<String, Object> editGarment(@PathVariable long id, @RequestBody Edit e) {
        Garment g = garments.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (e.name() != null) {
            g.setName(name(e.name()));
        }
        if (e.state() != null) {
            g.setState(oneOfStates(e.state()));
        }
        if (e.price() != null) {
            g.setPrice(price(e.price()));
        }
        if (e.url() != null) {
            g.setUrl(link(e.url()));
        }
        if (e.words() != null) {
            String words = e.words().strip().replaceAll("\\s+", " ");
            if (words.isEmpty() || words.length() > 400) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Describe it in a few words.");
            }
            g.setWords(words);
        }
        garments.save(g);
        return state(null);
    }

    @DeleteMapping("/api/garments/{id}")
    public Map<String, Object> removeGarment(@PathVariable long id) {
        studio.removeGarment(id);
        return state(null);
    }

    private static String name(String name) {
        String n = name == null ? "" : name.strip().replaceAll("\\s+", " ");
        if (n.isEmpty() || n.length() > 80) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Give it a short name.");
        }
        return n;
    }

    private static String oneOfStates(String state) {
        if (!Garment.STATES.contains(state)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "It is owned, ordered or a wish.");
        }
        return state;
    }

    private static String price(String price) {
        String p = price == null ? "" : price.strip();
        if (p.length() > 30) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That price is too long.");
        }
        return p.isEmpty() ? null : p;
    }

    private static String link(String url) {
        String u = url == null ? "" : url.strip();
        if (u.isEmpty()) {
            return null;
        }
        if (u.length() > 1000 || !(u.startsWith("https://") || u.startsWith("http://")) || u.chars().anyMatch(c -> c <= ' ')) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "That link does not look like a web address.");
        }
        return u;
    }

    private Map<String, Object> state(Long made) {
        Map<String, Object> out = new LinkedHashMap<>();
        // The one twin, or none yet.
        TwinPicture chosen = twins.findFirstByChosenTrue().orElse(null);
        out.put("twin", chosen == null ? null : Map.of("file", chosen.getFile()));

        List<Map<String, Object>> ps = new ArrayList<>();
        for (Place p : places.findAllByOrderByPositionAscIdAsc()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", p.getId());
            m.put("name", p.getName());
            // The twin standing there in plain clothes, once it has been made for this twin.
            m.put("file", chosen != null && chosen.getId().equals(p.getBaseTwin()) ? p.getBase() : null);
            ps.add(m);
        }
        out.put("places", ps);

        List<Map<String, Object>> gs = new ArrayList<>();
        for (Garment g : garments.findAllByOrderByPositionAscIdAsc()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", g.getId());
            m.put("slot", g.getSlot());
            m.put("name", g.getName());
            m.put("shop", g.getShop());
            m.put("price", g.getPrice());
            m.put("url", g.getUrl());
            m.put("state", g.getState());
            m.put("words", g.getWords());
            m.put("card", g.getCard());
            gs.add(m);
        }
        out.put("garments", gs);

        List<Map<String, Object>> ls = new ArrayList<>();
        if (chosen != null) {
            for (Look l : looks.findAllByTwinOrderByIdDesc(chosen.getId())) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", l.getId());
                m.put("place", l.getPlace());
                m.put("top", l.getTop());
                m.put("bottom", l.getBottom());
                m.put("shoes", l.getShoes());
                m.put("coat", l.getCoat());
                m.put("file", l.getFile());
                m.put("seconds", l.getSeconds());
                m.put("spin", l.getSpin());
                if (spins.turning(l.getId())) {
                    m.put("turning", true);
                } else if (l.getSpin() == null && spins.problem(l.getId()) != null) {
                    m.put("spinProblem", spins.problem(l.getId()));
                }
                ls.add(m);
            }
        }
        out.put("looks", ls);
        // What today's free pictures and the paid clips allow, and what the clips cost this month.
        // "resets": when more looks are expected. "late": that time has passed and Cloudflare still refuses (resets is 0).
        // "check": while Cloudflare refuses, when the app asks it again by itself; the page looks again just after.
        out.put("free", Map.of("looks", allowance.looksLeft(), "perDay", Allowance.PER_DAY / Allowance.PER_LOOK, "resets", allowance.backAt(),
                "late", allowance.late(), "check", allowance.nextCheck(), "day", Allowance.nextReset()));
        int month = spins.madeThisMonth();
        Map<String, Object> clips = new LinkedHashMap<>();
        clips.put("ready", spins.ready());
        clips.put("left", spins.leftToday());
        clips.put("perDay", Spins.PER_DAY);
        clips.put("price", spins.price());
        clips.put("month", month);
        clips.put("monthCost", spins.cost(month));
        out.put("spins", clips);
        if (made != null) {
            out.put("made", made);
        }
        return out;
    }
}
