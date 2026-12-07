package server;

import org.junit.Test;
import shared.Card;
import java.util.*;
import static org.junit.Assert.*;
import static shared.Card.Color.*;
import static shared.Card.Kind.*;

public class GameEngineTest {
    @Test public void standardDeckAndTenPlayerDeal() {
        var deck = Deck.standard();
        assertEquals(108, deck.size());
        assertEquals(108, deck.stream().map(Card::id).distinct().count());
        assertEquals(76, deck.stream().filter(card -> card.kind() == NUMBER).count());
        for (Card.Color color : Card.Color.values()) {
            assertEquals(1, deck.stream().filter(c -> c.color() == color && c.number() == 0).count());
            for (Card.Kind kind : List.of(SKIP, REVERSE, DRAW_TWO))
                assertEquals(2, deck.stream().filter(c -> c.color() == color && c.kind() == kind).count());
        }
        assertEquals(4, deck.stream().filter(c -> c.kind() == WILD).count());
        assertEquals(4, deck.stream().filter(c -> c.kind() == WILD_FOUR).count());
        var players = java.util.stream.IntStream.range(0, 10).mapToObj(i -> "P" + i).toList();
        var engine = new GameEngine(players);
        players.forEach(player -> assertEquals(7, engine.hand(player).size()));
        assertEquals(37, engine.stockCount());
    }

    @Test public void firstTurnCanStartWithAnyPlayerAndRunsClockwise() {
        var engine = new GameEngine(List.of("A", "B", "C"));
        engine.startWith("C");
        assertEquals("C", engine.current());
        assertEquals(1, engine.direction());
        assertThrows(IllegalArgumentException.class, () -> engine.startWith("Z"));
    }

    @Test public void replacesAnActionOpener() {
        var first = number("first", R, 8);
        var action = new Card("action", R, SKIP, -1);
        var hand = List.of(number("filler", Y, 1));
        var engine = game(hand, hand, action, first);
        assertEquals(first, engine.top());
        assertEquals(1, engine.stockCount());
        assertEquals("A", engine.current());
    }

    @Test public void stacksAcrossKindsAndDrawsAccumulatedPenalty() {
        var two = new Card("two", R, DRAW_TWO, -1);
        var four = new Card("four", null, WILD_FOUR, -1);
        var engine = game(List.of(two), List.of(four), number("opener", R, 2),
            number("extra1", G, 8), number("extra2", G, 8), number("extra3", G, 8),
            number("extra4", G, 8), number("extra5", G, 8), number("extra6", G, 8));
        engine.play("A", "two", null);
        assertEquals(2, engine.penalty());
        assertTrue(engine.canStackPenalty());
        engine.play("B", "four", G);
        assertEquals(6, engine.penalty());
        assertFalse(engine.canStackPenalty());
        assertEquals(G, engine.color());
        assertEquals(6, engine.draw("A"));
        assertEquals(0, engine.penalty());
        assertEquals("B", engine.current());
    }

    @Test public void canKeepEitherWildAndDrawOne() {
        for (Card.Kind kind : List.of(WILD, WILD_FOUR)) {
            var wild = new Card("wild", null, kind, -1);
            var engine = game(List.of(wild), List.of(), number("opener", R, 2), number("drawn", G, 8));
            assertEquals(1, engine.draw("A"));
            assertTrue(engine.hand("A").contains(wild));
            assertEquals(8, engine.hand("A").size());
            assertEquals("B", engine.current());
        }
    }

    @Test public void canKeepWildFourAndTakeThePendingPenalty() {
        var two = new Card("two", R, DRAW_TWO, -1);
        var four = new Card("four", null, WILD_FOUR, -1);
        var engine = game(List.of(two), List.of(four), number("opener", R, 2),
            number("draw1", G, 8), number("draw2", G, 9));
        engine.play("A", "two", null);
        assertEquals(2, engine.draw("B"));
        assertTrue(engine.hand("B").contains(four));
        assertEquals(0, engine.penalty());
        assertEquals("A", engine.current());
    }

    @Test public void canKeepDrawTwoAndTakeThePendingPenalty() {
        var two = new Card("two", R, DRAW_TWO, -1);
        var reply = new Card("reply", G, DRAW_TWO, -1);
        var engine = game(List.of(two), List.of(reply), number("opener", R, 2),
            number("draw1", G, 8), number("draw2", G, 9));
        engine.play("A", "two", null);
        assertEquals(2, engine.draw("B"));
        assertTrue(engine.hand("B").contains(reply));
        assertEquals(0, engine.penalty());
        assertEquals("A", engine.current());
    }

    @Test public void canPassAndKeepAPlayableDrawnAction() {
        for (Card.Kind kind : List.of(SKIP, REVERSE, DRAW_TWO, WILD, WILD_FOUR)) {
            var action = new Card("action", kind == WILD || kind == WILD_FOUR ? null : R, kind, -1);
            var opener = number("opener", R, 2);
            var engine = game(List.of(), List.of(), opener, action);
            assertFalse(engine.canPassDraw("A"));
            assertEquals(1, engine.draw("A"));
            assertTrue(engine.canPassDraw("A"));
            assertFalse(engine.canPassDraw("B"));
            assertThrows(IllegalArgumentException.class, () -> engine.passDraw("B"));
            engine.passDraw("A");
            assertEquals("B", engine.current());
            assertEquals(opener, engine.top());
            assertEquals(0, engine.penalty());
            assertTrue(engine.hand("A").contains(action));
            assertFalse(engine.canPassDraw("A"));
        }
    }

    @Test public void cannotPassAfterDrawingAPlayableNumber() {
        var engine = game(List.of(), List.of(), number("opener", R, 2), number("drawn", R, 6));
        assertEquals(1, engine.draw("A"));
        assertFalse(engine.canPassDraw("A"));
        assertThrows(IllegalArgumentException.class, () -> engine.passDraw("A"));
        engine.play("A", "drawn", null);
        assertEquals("B", engine.current());
    }

    @Test public void canDrawWithAPlayableColoredCardInHand() {
        var wild = new Card("wild", null, WILD, -1);
        var engine = game(List.of(wild, number("red", R, 3)), List.of(),
            number("opener", R, 2), number("drawn", G, 8));
        assertEquals(1, engine.draw("A"));
        assertEquals(8, engine.hand("A").size());
        assertEquals(0, engine.stockCount());
        assertEquals("B", engine.current());
    }

    @Test public void canPlayEitherWildWithMatchingColorInHand() {
        for (Card.Kind kind : List.of(WILD, WILD_FOUR)) {
            var engine = game(List.of(new Card("wild", null, kind, -1), number("red", R, 3)),
                List.of(), number("opener", R, 2));
            engine.validateWild("A", "wild");
            engine.play("A", "wild", G);
            assertEquals(G, engine.color());
            assertEquals(kind == WILD_FOUR ? 4 : 0, engine.penalty());
            assertEquals(6, engine.hand("A").size());
        }
    }

    @Test public void previewingWildDoesNotCommitThePlay() {
        var wild = new Card("wild", null, WILD_FOUR, -1);
        var opener = number("opener", R, 2);
        var engine = game(List.of(wild), List.of(), opener);
        engine.validateWild("A", wild.id());
        assertEquals("A", engine.current());
        assertEquals(opener, engine.top());
        assertTrue(engine.hand("A").contains(wild));
        assertEquals(0, engine.penalty());
        engine.play("A", wild.id(), G);
        assertEquals(wild, engine.top());
        assertEquals(G, engine.color());
        assertEquals(4, engine.penalty());
    }

    @Test public void unoOpensOnlyAtOneAndCanBeCalledOrCaught() {
        var caught = unoGame();
        assertThrows(IllegalArgumentException.class, () -> caught.callUno("A"));
        reachOne(caught);
        assertEquals(Set.of("A"), caught.unoOpen());
        assertEquals(2, caught.catchUno("B", "A"));
        assertEquals(3, caught.hand("A").size());
        assertTrue(caught.unoOpen().isEmpty());

        var called = unoGame();
        reachOne(called);
        called.callUno("A");
        assertThrows(IllegalArgumentException.class, () -> called.catchUno("B", "A"));
        assertEquals(1, called.hand("A").size());

        var expired = unoGame();
        reachOne(expired);
        expired.play("B", "b5", null);
        assertThrows(IllegalArgumentException.class, () -> expired.catchUno("B", "A"));
    }

    @Test public void recycleKeepsTheTopCard() {
        var engine = game(List.of(number("played", R, 5)), List.of(), number("opener", R, 2));
        assertEquals(0, engine.stockCount());
        engine.play("A", "played", null);
        assertEquals(1, engine.draw("B"));
        assertEquals("played", engine.top().id());
        assertTrue(engine.hand("B").stream().anyMatch(card -> card.id().equals("opener")));
    }

    @Test public void leaderboardRewardsAndForfeits() {
        var engine = new GameEngine(List.of("A", "B", "C"));
        engine.leave("B");
        assertFalse(engine.over());
        assertEquals("A", engine.current());
        assertTrue(engine.forfeited("B"));
        engine.leave("A");
        assertTrue(engine.over());
        assertEquals(List.of("C", "A", "B"), engine.ranking());
        assertEquals(List.of(200, 100, 50, 0), List.of(
            GameEngine.coins(1), GameEngine.coins(2), GameEngine.coins(3), GameEngine.coins(4)));
    }

    @Test public void finishesOnceAllButOnePlayerHaveRanked() {
        for (int size : new int[]{3, 4}) {
            var names = java.util.stream.IntStream.range(0, size).mapToObj(i -> "P" + i).toList();
            var deck = new ArrayList<Card>();
            for (int turn = 0; turn < 7; turn++) {
                for (String name : names) deck.add(number(name + "-" + turn, R, turn));
            }
            deck.add(number("opener", R, 9));
            var game = new GameEngine(names, deck, new Random(7), false);
            for (int turn = 0; turn < 6; turn++) {
                for (String name : names) game.play(name, name + "-" + turn, null);
            }
            for (int i = 0; i < size - 1; i++) {
                assertFalse(game.over());
                String name = names.get(i);
                game.play(name, name + "-6", null);
            }
            assertTrue(game.over());
            assertEquals(names, game.ranking());
            assertEquals(1, game.hand(names.get(size - 1)).size());
        }
    }

    private static GameEngine unoGame() {
        var a = new ArrayList<Card>();
        var b = new ArrayList<Card>();
        for (int i = 0; i < 6; i++) {
            a.add(number("a" + i, R, i));
            b.add(number("b" + i, R, i));
        }
        return game(a, b, number("opener", R, 9), number("draw1", B, 6), number("draw2", G, 6));
    }

    private static void reachOne(GameEngine engine) {
        for (int i = 0; i < 6; i++) {
            engine.play("A", "a" + i, null);
            if (i < 5) engine.play("B", "b" + i, null);
        }
    }

    private static GameEngine game(List<Card> a, List<Card> b, Card... stock) {
        var deck = new ArrayList<Card>();
        for (int i = 0; i < 7; i++) {
            deck.add(i < a.size() ? a.get(i) : number("ax" + i, Y, 9));
            deck.add(i < b.size() ? b.get(i) : number("bx" + i, B, 9));
        }
        deck.addAll(List.of(stock));
        return new GameEngine(List.of("A", "B"), deck, new Random(7), false);
    }

    private static Card number(String id, Card.Color color, int number) {
        return new Card(id, color, NUMBER, number);
    }
}

