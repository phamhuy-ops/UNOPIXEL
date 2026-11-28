package shared;

public record Card(String id, Color color, Kind kind, int number) {
    public enum Color { R, B, G, Y }
    public enum Kind { NUMBER, SKIP, REVERSE, DRAW_TWO, WILD, WILD_FOUR }
    public String art() {
        return switch (kind) {
            case NUMBER -> color + "_" + number;
            case WILD, WILD_FOUR -> kind.name();
            default -> color + "_" + kind;
        };
    }
}
