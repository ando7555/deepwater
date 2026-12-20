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
    private final GrammarSearch search;

    public GrammarController(GrammarMap map, GrammarSearch search) {
        this.map = map;
        this.search = search;
    }

    @GetMapping("/{language}")
    List<GrammarMap.Point> points(@PathVariable String language) {
        return map.points(language);
    }

    /** "how": KEYWORDS while the vector search is not built; the screen says it is a word match. */
    @GetMapping("/{language}/search")
    SearchResult search(@PathVariable String language, @RequestParam("q") String query) {
        return new SearchResult("KEYWORDS", search.search(language, query, 5));
    }

    public record SearchResult(String how, List<GrammarSearch.Match> matches) {}
}
