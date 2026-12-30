import dev.inkpad.Point;
import dev.inkpad.Vectors;
import java.util.ArrayList;
import java.util.List;

/** Host-side codec benchmark. Excludes SQLite, Android UI and GPU work. */
class CodecBenchmark {
    public static void main(String[] args) {
        List<Point> points = new ArrayList<>();
        for (int i=0; i<100; i++) {
            points.add(new Point(i, (float)Math.sin(i), i/100f, .15f, i*8));
        }
        for (int run=0; run<4; run++) {
            long total=0;
            long started=System.nanoTime();
            for (int j=0; j<10000; j++) {
                byte[] bytes=Vectors.INSTANCE.pack(points);
                if (!points.equals(Vectors.INSTANCE.read(bytes))) throw new AssertionError(j);
                total+=bytes.length;
            }
            System.out.printf("run %d, %d bytes, %.3f s%n",run,total,(System.nanoTime()-started)/1e9);
        }
    }
}
