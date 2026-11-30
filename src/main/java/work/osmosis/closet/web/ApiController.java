package work.osmosis.closet.web;

import eu.osmosis.auth.core.RequiresPrivilege;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import work.osmosis.closet.Pictures;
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

    public ApiController(Studio studio, Pictures pictures, Allowance allowance, TwinPictureRepository twins,
            PlaceRepository places, GarmentRepository garments, LookRepository looks) {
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

    /** One more picture to choose the twin from. */
    @PostMapping("/api/twin/pictures")
    public Map<String, Object> anotherTwin() {
        studio.anotherTwin();
        return state(null);
    }

    /** This picture is the twin from now on. Looks made on another twin stay stored and come back with it. */
    @PostMapping("/api/twin/choose/{id}")
    public Map<String, Object> chooseTwin(@PathVariable long id) {
        TwinPicture pick = twins.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        for (TwinPicture t : twins.findAll()) {
            if (t.isChosen() != t.getId().equals(pick.getId())) {
                t.setChosen(t.getId().equals(pick.getId()));
                twins.save(t);
            }
        }
        return state(null);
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
        });
        return state(null);
    }

    private Map<String, Object> state(Long made) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<TwinPicture> all = twins.findAllByOrderByIdAsc();
        TwinPicture chosen = all.stream().filter(TwinPicture::isChosen).findFirst().orElse(null);
        Map<String, Object> twin = new LinkedHashMap<>();
        twin.put("chosen", chosen == null ? null : chosen.getId());
        twin.put("pictures", all.stream().map(t -> Map.of("id", t.getId(), "file", t.getFile())).toList());
        out.put("twin", twin);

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
                ls.add(m);
            }
        }
        out.put("looks", ls);
        out.put("free", Map.of("looks", allowance.looksLeft(), "resets", Allowance.nextReset()));
        if (made != null) {
            out.put("made", made);
        }
        return out;
    }
}
