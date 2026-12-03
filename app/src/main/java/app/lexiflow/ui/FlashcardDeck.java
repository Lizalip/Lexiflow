package app.lexiflow.ui;

import java.util.ArrayDeque;
import java.util.List;

final class FlashcardDeck {
    record Card(String word,String translation,String language) {}

    private final ArrayDeque<Card> cards;
    private boolean revealed;

    FlashcardDeck(List<Card> cards) { this.cards = new ArrayDeque<>(cards); }
    Card current() { return cards.peekFirst(); }
    int remaining() { return cards.size(); }
    boolean revealed() { return revealed; }
    void flip() { if (current() != null) revealed = !revealed; }
    void advance(boolean again) {
        var card = cards.pollFirst();
        if (again && card != null) cards.addLast(card);
        revealed = false;
    }
}
