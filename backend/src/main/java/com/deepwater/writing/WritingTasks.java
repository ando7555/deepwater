package com.deepwater.writing;

import java.io.IOException;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/** The handwritten writing tasks, read once from writing/tasks.json. */
@Component
public class WritingTasks {
    private final List<Task> tasks;

    public WritingTasks(ObjectMapper json) throws IOException {
        this.tasks = json.readValue(new ClassPathResource("writing/tasks.json").getInputStream().readAllBytes(),
                new TypeReference<List<Task>>() {});
    }

    public List<Task> forLanguage(String language) {
        return tasks.stream().filter(task -> task.language().equals(language)).toList();
    }

    public List<Task> all() { return tasks; }

    public Task get(String id) {
        return tasks.stream().filter(task -> task.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Writing task not found."));
    }

    /** points are the things the text must contain, like the teacher's "Kto zaprasza?". */
    public record Task(String id, String language, String level, String genre, String title, String prompt,
                       String promptEnglish, int minWords, int maxWords, List<String> points) {}
}
