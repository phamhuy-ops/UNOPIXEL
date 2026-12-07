package server;

import shared.Card;
import shared.Card.Color;
import shared.Card.Kind;
import java.util.*;

public final class GameEngine {
    private final List<String> active;
    private final Map<String, List<Card>> hands = new LinkedHashMap<>();
    private final List<Card> stock;
    private final List<Card> discard = new ArrayList<>();
    private final List<String> finished = new ArrayList<>();
    private final List<String> forfeited = new ArrayList<>();
    private final Set<String> unoOpen = new LinkedHashSet<>();
    private final Random random;
    private int turn;
    private int direction = 1;
    private int penalty;
    private Color color;
    private Card drawn;

    public GameEngine(List<String> players) {
        this(players, Deck.standard(), new Random(), true);
    }

    // The supplied deck and random source support deterministic engine tests.
    public GameEngine(List<String> players, List<Card> deck, Random random, boolean shuffle) {
        require(players.size() >= 2 && players.size() <= 10, "Need 2 to 10 players");
        require(new HashSet<>(players).size() == players.size(), "Duplicate player");
        this.random = random;
        active = new ArrayList<>(players);
        stock = new ArrayList<>(deck);
        if (shuffle) Collections.shuffle(stock, random);
        for (String player : players) hands.put(player, new ArrayList<>());
        for (int round = 0; round < 7; round++)
            for (String player : players) hands.get(player).add(take());
        require(stock.stream().anyMatch(card -> card.kind() == Kind.NUMBER), "Missing numeric opener");
        Card first = take();
        while (first.kind() != Kind.NUMBER) {
            stock.add(first);
            Collections.shuffle(stock, random);
            first = take();
        }
        discard.add(first);
        color = first.color();
    }

    /** Hands the first turn to the given player; play then runs clockwise (direction 1 follows the seating order). */
    public void startWith(String player) {
        require(active.contains(player), "Unknown player");
        turn = active.indexOf(player);
    }

    public String current() { return over() ? null : active.get(turn); }
    public Card top() { return discard.get(discard.size() - 1); }
    public Color color() { return color; }
    public int direction() { return direction; }
    public int penalty() { return penalty; }

    public boolean canStackPenalty() {
        return !over() && penalty > 0 && hands.get(current()).stream().anyMatch(this::legal);
    }
    public int stockCount() { return stock.size(); }
    public boolean over() { return active.size() <= 1; }
    public List<Card> hand(String player) { return List.copyOf(hands.get(player)); }
    public Set<String> unoOpen() { return Set.copyOf(unoOpen); }
    public boolean forfeited(String player) { return forfeited.contains(player); }
    public Map<String, Integer> counts() {
        var result = new LinkedHashMap<String, Integer>();
        active.forEach(player -> result.put(player, hands.get(player).size()));
        return result;
    }
    public List<String> ranking() {
        var result = new ArrayList<>(finished);
        if (over()) result.addAll(active);
        for (int i = forfeited.size() - 1; i >= 0; i--) result.add(forfeited.get(i));
        return List.copyOf(result);
    }
    public static int coins(int place) {
        return switch (place) { case 1 -> 200; case 2 -> 100; case 3 -> 50; default -> 0; };
    }

    private Card playableCard(String player, String id) {
        requireTurn(player);
        var hand = hands.get(player);
        Card card = hand.stream().filter(item -> item.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Card is not in your hand"));
        require(drawn == null || drawn.equals(card), "Play the card you just drew");
        require(legal(card), "That card cannot be played");
        return card;
    }

    public void validateWild(String player, String id) {
        require(playableCard(player, id).color() == null, "That card does not choose a color");
    }

    public void play(String player, String id, Color chosen) {
        Card card = playableCard(player, id);
        require(card.color() != null || chosen != null, "Choose a color");
        closeOtherUno(player);
        var hand = hands.get(player);
        hand.remove(card);
        discard.add(card);
        color = card.color() == null ? chosen : card.color();
        drawn = null;
        int steps = 1;
        switch (card.kind()) {
            case SKIP -> steps = 2;
            case REVERSE -> {
                direction = -direction;
                if (active.size() == 2) steps = 2;
            }
            case DRAW_TWO -> penalty += 2;
            case WILD_FOUR -> penalty += 4;
            default -> { }
        }
        if (hand.size() == 1) unoOpen.add(player);
        if (hand.isEmpty()) {
            String next = next(steps);
            finished.add(player);
            active.remove(player);
            unoOpen.remove(player);
            turn = Math.max(0, active.indexOf(next));
        } else {
            turn = active.indexOf(next(steps));
        }
    }

    public int draw(String player) {
        requireTurn(player);
        require(drawn == null, "Play the card you just drew");
        List<Card> hand = hands.get(player);
        int requested = penalty == 0 ? 1 : penalty;
        int received = drawInto(hand, requested);
        unoOpen.remove(player);
        if (penalty == 0 && received == 1 && legal(hand.get(hand.size() - 1))) {
            drawn = hand.get(hand.size() - 1);
        } else {
            penalty = 0;
            closeOtherUno(player);
            turn = active.indexOf(next(1));
        }
        return received;
    }

    public boolean canPassDraw(String player) {
        return player.equals(current()) && drawn != null && drawn.kind() != Kind.NUMBER;
    }

    public void passDraw(String player) {
        requireTurn(player);
        require(canPassDraw(player), "Chỉ có thể bỏ lượt sau khi rút được lá hành động có thể đánh.");
        drawn = null;
        closeOtherUno(player);
        turn = active.indexOf(next(1));
    }

    public void callUno(String player) {
        require(!over() && unoOpen.remove(player), "UNO is not available");
    }

    public int catchUno(String player, String target) {
        require(!over() && active.contains(player) && !player.equals(target), "Invalid UNO catch");
        require(unoOpen.remove(target), "That player cannot be caught");
        return drawInto(hands.get(target), 2);
    }

    public void leave(String player) {
        int index = active.indexOf(player);
        if (index < 0 || over()) return;
        String following = next(1);
        String oldCurrent = current();
        List<Card> hand = hands.get(player);
        stock.addAll(hand);
        hand.clear();
        Collections.shuffle(stock, random);
        active.remove(index);
        forfeited.add(player);
        unoOpen.remove(player);
        if (player.equals(oldCurrent)) {
            drawn = null;
            turn = active.indexOf(following);
        } else {
            turn = active.indexOf(oldCurrent);
        }
    }

    private boolean legal(Card card) {
        if (card.kind() == Kind.WILD_FOUR) return true;
        if (penalty > 0) return card.kind() == Kind.DRAW_TWO;
        return card.kind() == Kind.WILD || card.color() == color
            || (card.kind() == top().kind() && card.number() == top().number());
    }

    private void closeOtherUno(String player) {
        unoOpen.removeIf(target -> !target.equals(player));
    }

    private int drawInto(List<Card> hand, int count) {
        int received = 0;
        while (received < count && (!stock.isEmpty() || discard.size() > 1)) {
            hand.add(take());
            received++;
        }
        return received;
    }

    private Card take() {
        if (stock.isEmpty()) {
            Card top = discard.remove(discard.size() - 1);
            stock.addAll(discard);
            discard.clear();
            discard.add(top);
            Collections.shuffle(stock, random);
        }
        return stock.remove(0);
    }

    private String next(int steps) {
        return active.get(Math.floorMod(turn + direction * steps, active.size()));
    }

    private void requireTurn(String player) {
        require(Objects.equals(current(), player) && !over(), "Wait for your turn");
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalArgumentException(reason);
    }
}

