import java.nio.file.Path;

/** BillionBeers source launcher. Javassist comes from the pinned Japicmp archive. */
public final class Run {
    public static void main(String[] args) {
        try {
            if (args.length != 2) throw new IllegalArgumentException("Expected inputs.tsv and report.tsv");
            var manifest = CheckDependencyLinkage.Manifest.read(Path.of(args[0]));
            System.exit(new CheckDependencyLinkage().run(manifest, Path.of(args[1])));
        } catch (Exception | LinkageError error) {
            System.err.println("Linkage analysis could not complete: " + error);
            error.printStackTrace();
            System.exit(2);
        }
    }
}
