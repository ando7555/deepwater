package com.deepwater.echo;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The grammar map of a language, and a search over it for a mistake or a question. Signed-in learners only. */
@RestController
@RequestMapping("/api/v1/echo/grammar")
public class GrammarController {
    private final GrammarMap map;
    private final GrammarLookup lookup;

    public GrammarController(GrammarMap map, GrammarLookup lookup) {
        this.map = map;
        this.lookup = lookup;
    }

    @GetMapping("/{language}")
    List<GrammarMap.Point> points(@PathVariable String language) {
        return map.points(language);
    }

    /** "how" is VECTOR or KEYWORDS, so the screen can say which search answered. */
    @GetMapping("/{language}/search")
    GrammarLookup.Result search(@PathVariable String language, @RequestParam("q") String query) {
        return lookup.find(language, query, 5);
    }
}
