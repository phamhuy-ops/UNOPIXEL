package server;

import shared.Card;
import shared.Card.Color;
import shared.Card.Kind;
import java.util.ArrayList;
import java.util.List;

public final class Deck {
    private Deck() {}

    public static List<Card> standard() {
        var deck = new ArrayList<Card>();
        for (Color color : Color.values()) {
            for (int number = 0; number <= 9; number++)
                add(deck, color, Kind.NUMBER, number, number == 0 ? 1 : 2);
            for (Kind kind : List.of(Kind.SKIP, Kind.REVERSE, Kind.DRAW_TWO))
                add(deck, color, kind, -1, 2);
        }
        add(deck, null, Kind.WILD, -1, 4);
        add(deck, null, Kind.WILD_FOUR, -1, 4);
        return deck;
    }

    private static void add(List<Card> deck, Color color, Kind kind, int number, int count) {
        for (int copy = 1; copy <= count; copy++) {
            var face = new Card("", color, kind, number);
            deck.add(new Card(face.art() + "_" + copy, color, kind, number));
        }
    }
}
