package rodoco.ostromoukhov;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Paths;

import junit.framework.Test;
import junit.framework.TestCase;
import junit.framework.TestSuite;
import ostromoukhov.Main;

/**
 * Unit test for simple App.
 */
public class AppTest extends TestCase {
	/**
	 * Create the test case
	 *
	 * @param testName name of the test case
	 */
	public AppTest(String testName) {
		super(testName);
	}

	/**
	 * @return the suite of tests being tested
	 */
	public static Test suite() {
		return new TestSuite(AppTest.class);
	}

	/**
	 * Rigourous Test :-)
	 * 
	 * @throws IOException
	 */
	public void testApp() throws IOException {
		assertTrue(true);
	}

	/**
	 * Test du main
	 * 
	 * @throws IOException
	 * @throws URISyntaxException
	 */
	public void testMain() throws IOException, URISyntaxException {
		Path dossierResources = Paths.get("src", "test", "resources")
			.toAbsolutePath();

		PrintStream originalOut = System.out;
		ByteArrayOutputStream buffer = new ByteArrayOutputStream();

		// Écrit simultanément dans la console Eclipse et dans le buffer
		OutputStream teeStream = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				originalOut.write(b);
				buffer.write(b);
			}

			@Override
			public void write(byte[] b, int off, int len) throws IOException {
				originalOut.write(b, off, len);
				buffer.write(b, off, len);
			}
		};

		System.setOut(new PrintStream(teeStream, true, StandardCharsets.UTF_8));

		try {
			Main.main(new String[] { dossierResources + "/standing.jpg", dossierResources + "/standing_d.jpg", "50000",
					"5", "AVERAGE", "42", "true", "1.00", "1.10", "400" });
		} finally {
			System.setOut(originalOut);
		}

		String sortie = buffer.toString(StandardCharsets.UTF_8);
		assertTrue(sortie.contains("OK -> PNG"));
	}

	public void testMainBack() throws Exception {
		Path dossierResources = Paths.get("src", "test", "resources")
			.toAbsolutePath();

		PrintStream originalOut = System.out;
		ByteArrayOutputStream buffer = new ByteArrayOutputStream();

		// Écrit simultanément dans la console Eclipse et dans le buffer
		OutputStream teeStream = new OutputStream() {
			@Override
			public void write(int b) throws IOException {
				originalOut.write(b);
				buffer.write(b);
			}

			@Override
			public void write(byte[] b, int off, int len) throws IOException {
				originalOut.write(b, off, len);
				buffer.write(b, off, len);
			}
		};

		System.setOut(new PrintStream(teeStream, true, StandardCharsets.UTF_8));

		try {
			Main.main(
					new String[] { dossierResources + "/standing_back.jpeg", dossierResources + "/standing_back_d.jpeg",
							"50000", "5", "AVERAGE", "42", "true", "1.00", "1.10", "400" });
		} finally {
			System.setOut(originalOut);
		}

		String sortie = buffer.toString(StandardCharsets.UTF_8);
		assertTrue(sortie.contains("OK -> PNG"));
	}

}
