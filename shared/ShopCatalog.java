package shared;

import java.util.List;

public final class ShopCatalog {
    public enum Category {
        PET("Thú cưng"), NAMETAG("Nametag"), FRAME("Khung đại diện"), EMOJI("Emoji");

        private final String label;
        Category(String label) { this.label = label; }
        public String label() { return label; }
    }

    public record Item(String id, Category category, String name, int price, int color) {}

    public static final List<Item> ITEMS = List.of(
        new Item("pet-cloud-cat", Category.PET, "Mèo Mây", 350, 0x98CAE5),
        new Item("pet-sunset-fox", Category.PET, "Cáo Hoàng Hôn", 500, 0xF3A663),
        new Item("tag-sky", Category.NAMETAG, "Phi Hành Gia", 200, 0xA5B4F6),
        new Item("tag-spark", Category.NAMETAG, "Tia Chớp", 300, 0xF6D46E),
        new Item("frame-mint", Category.FRAME, "Viền Bạc Hà", 250, 0x78D6BA),
        new Item("frame-gold", Category.FRAME, "Viền Vàng Pixel", 400, 0xECC265),
        new Item("emoji-smile", Category.EMOJI, "Cười Mỉm", 100, 0xF4CD67),
        new Item("emoji-wow", Category.EMOJI, "Bất Ngờ", 120, 0xEFB79D)
    );

    private ShopCatalog() {}
}
