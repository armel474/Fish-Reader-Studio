package app.fishreadv2;
public class BubbleSizeTest {
    public static void main(String[] args) {
        if (BubbleSize.clamp(-1) != 28 || BubbleSize.clamp(99) != 56 || BubbleSize.DEFAULT != 40)
            throw new AssertionError("invalid bounds");
        for (int i = 28; i <= 56; i++) {
            if (BubbleSize.clamp(i) != i || BubbleSize.touch(i) < 48 || BubbleSize.touch(i) < i
                    || BubbleSize.glyph(i) < 12 || BubbleSize.glyph(i) > i / 2)
                throw new AssertionError("invalid dimensions at " + i);
        }
        System.out.println("29 bubble sizes and bounds verified");
    }
}
