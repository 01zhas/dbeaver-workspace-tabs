import org.junit.platform.launcher.*;
import org.junit.platform.launcher.core.*;
import org.junit.platform.launcher.listeners.*;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;
import java.io.PrintWriter;

/** Minimal JUnit 5 launcher (no console-standalone jar needed). Exit code 1 on failure. */
public class TestRunner {
	public static void main(String[] args) {
		var req = LauncherDiscoveryRequestBuilder.request().selectors(selectPackage(args.length > 0 ? args[0] : "com.abapblog")).build();
		var summary = new SummaryGeneratingListener();
		LauncherFactory.create().execute(req, summary);
		var w = new PrintWriter(System.out);
		summary.getSummary().printTo(w);
		summary.getSummary().printFailuresTo(w, 20);
		w.flush();
		System.exit(summary.getSummary().getTotalFailureCount() == 0 && summary.getSummary().getTestsFoundCount() > 0 ? 0 : 1);
	}
}
