package shared;

public final class AccountName {
    private AccountName() {}

    public static boolean validForRegistration(String name) {
        int length = name.codePointCount(0, name.length());
        return length >= 1 && length <= 20
            && name.codePoints().allMatch(character -> Character.isLetterOrDigit(character) || character == '_');
    }
}
