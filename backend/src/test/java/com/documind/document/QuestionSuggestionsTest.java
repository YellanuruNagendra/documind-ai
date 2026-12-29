package com.documind.document;

import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class QuestionSuggestionsTest {
    @Test void prioritizesAverageOnlyWhenItsHeadingExistsAndBoundsSuggestions() {
        var questions=QuestionSuggestions.from(List.of("Shortcut # 1 – Ratio\nShortcut #2 - Partnership\nShortcut #3 — Mixtures\nShortcut # 13 – Average\n","Shortcut #13 - Average\n"));
        assertThat(questions).hasSize(4).doesNotHaveDuplicates();
        assertThat(questions.getFirst()).isEqualTo("What is Shortcut #13 (Average)?");
        assertThat(questions).contains("What is Shortcut #1 (Ratio)?").doesNotContain("What is Shortcut #3 (Mixtures)?");
    }
    @Test void ordinaryDocumentsGetGeneralPromptsWithoutInventedShortcutTopics() {
        assertThat(QuestionSuggestions.from(List.of("A document about project planning.")))
                .hasSize(2).noneMatch(question->question.contains("Shortcut"));
    }
    @Test void emptyCollectionsHaveNoSuggestions() {assertThat(QuestionSuggestions.from(List.of())).isEmpty();}
}
