package local.tv.home;

public final class StreamRateTest {

    public static void main(String[] args) {
        StreamRate rate = new StreamRate();
        check(rate.sample(1000, 0) == 0);
        check(rate.sample(2000, 1000000) == 8);
        check(rate.sample(2100, 2000000) == 8);
        check(rate.sample(3000, 2000000) == 8);
        check(rate.sample(4000, 2000000) == 0);
        check(rate.sample(5000, 0) == 0);
        check(rate.sample(6000, 500000) == 4);
        // A quality read from the file beats the same quality claimed by a website, at any speed,
        // but never beats a better quality.
        // Confirmed small pictures rank below plain SD; ordinary SD and unknown labels stay 480.
        System.out.println("7 incoming-rate checks passed");
    }

    private static void check(boolean value) {
        if (!value) throw new AssertionError();
    }
}
