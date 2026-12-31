package ostromoukhov;

import ostromoukhov.BlueNoiseGenerator.Point2D;
import ostromoukhov.DelaunayTriangulator.EdgeKey;
import ostromoukhov.DelaunayTriangulator.Triangle;
import ostromoukhov.DelaunayTriangulator.Triangulation;
import ostromoukhov.OstromoukhovDitherer.EdgeSymmetryMode;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class VectorPdfExporter {

	private VectorPdfExporter() {
	}

	/**
	 * Exporte le tramage vectoriel en PDF (1 unité PDF = 1 pixel de l'image
	 * source). Optionnellement, trace aussi le maillage de Delaunay en gris clair
	 * pour inspection.
	 */
	public static void exportPdf(File outputFile, double[][] grayImage, Triangulation triangulation,
			EdgeSymmetryMode symmetryMode, boolean drawDelaunayWireframe) throws IOException {
		int height = grayImage.length;
		int width = grayImage[0].length;

		List<Point2D> pts = triangulation.points();
		List<Triangle> tris = triangulation.triangles();

		Map<EdgeKey, Double> edgeK = OstromoukhovDitherer.computeEdgeKMap(grayImage, triangulation, symmetryMode);

		StringBuilder stream = new StringBuilder(tris.size() * 140);

		// Fond blanc
		stream.append("1 1 1 rg\n");
		stream.append(String.format(Locale.US, "0 0 %.4f %.4f re f\n", (double) width, (double) height));

		// Optionnel : tracé fin du maillage de Delaunay pour debug/visualisation
		if (drawDelaunayWireframe) {
			stream.append("0.82 0.88 0.95 RG\n");
			stream.append("0.25 w\n");
			for (Triangle t : tris) {
				Point2D a = pts.get(t.a);
				Point2D b = pts.get(t.b);
				Point2D c = pts.get(t.c);
				stream.append(String.format(Locale.US, "%.4f %.4f m %.4f %.4f l %.4f %.4f l h S\n", a.x(),
						height - a.y(), b.x(), height - b.y(), c.x(), height - c.y()));
			}
		}

		// Remplissage vectoriel noir des 3 coins tronqués (jusqu'à MAX_K = 2/3)
		stream.append("0 0 0 rg\n");
		for (Triangle t : tris) {
			Point2D a = pts.get(t.a);
			Point2D b = pts.get(t.b);
			Point2D c = pts.get(t.c);

			double kAB = clamp(edgeK.getOrDefault(new EdgeKey(t.a, t.b), 0.25), 0.0, OstromoukhovDitherer.MAX_K);
			double kBC = clamp(edgeK.getOrDefault(new EdgeKey(t.b, t.c), 0.25), 0.0, OstromoukhovDitherer.MAX_K);
			double kCA = clamp(edgeK.getOrDefault(new EdgeKey(t.c, t.a), 0.25), 0.0, OstromoukhovDitherer.MAX_K);

			if (OstromoukhovDitherer.isFullBlackTriangle(kAB, kBC, kCA)) {
				appendFilledTriangle(stream, a, b, c, height);
				continue;
			}

			// Coin A
			appendFilledTriangle(stream, a, lerp(a, b, kAB), lerp(a, c, kCA), height);
			// Coin B
			appendFilledTriangle(stream, b, lerp(b, a, kAB), lerp(b, c, kBC), height);
			// Coin C
			appendFilledTriangle(stream, c, lerp(c, a, kCA), lerp(c, b, kBC), height);
		}

		byte[] contentBytes = stream.toString().getBytes(StandardCharsets.US_ASCII);
		writeSinglePagePdf(outputFile, width, height, contentBytes);
	}

	private static void appendFilledTriangle(StringBuilder sb, Point2D p1, Point2D p2, Point2D p3, int pageHeight) {
		sb.append(String.format(Locale.US, "%.4f %.4f m %.4f %.4f l %.4f %.4f l h f\n", p1.x(), pageHeight - p1.y(),
				p2.x(), pageHeight - p2.y(), p3.x(), pageHeight - p3.y()));
	}

	private static void writeSinglePagePdf(File outputFile, int width, int height, byte[] contentStream)
			throws IOException {
		File parent = outputFile.getParentFile();
		if (parent != null) {
			parent.mkdirs();
		}

		ByteArrayOutputStream pdf = new ByteArrayOutputStream();
		List<Integer> offsets = new ArrayList<>();
		offsets.add(0);

		writeAscii(pdf, "%PDF-1.4\n");

		offsets.add(pdf.size());
		writeAscii(pdf, "1 0 obj\n<< /Type /Catalog /Pages 2 0 R >>\nendobj\n");

		offsets.add(pdf.size());
		writeAscii(pdf, "2 0 obj\n<< /Type /Pages /Kids [3 0 R] /Count 1 >>\nendobj\n");

		offsets.add(pdf.size());
		writeAscii(pdf, String.format(Locale.US,
				"3 0 obj\n<< /Type /Page /Parent 2 0 R /MediaBox [0 0 %d %d] /Contents 4 0 R /Resources << >> >>\nendobj\n",
				width, height));

		offsets.add(pdf.size());
		writeAscii(pdf, "4 0 obj\n<< /Length " + contentStream.length + " >>\nstream\n");
		pdf.write(contentStream);
		writeAscii(pdf, "\nendstream\nendobj\n");

		int xrefStart = pdf.size();
		writeAscii(pdf, "xref\n0 " + offsets.size() + "\n");
		writeAscii(pdf, "0000000000 65535 f \n");
		for (int i = 1; i < offsets.size(); i++) {
			writeAscii(pdf, String.format(Locale.US, "%010d 00000 n \n", offsets.get(i)));
		}

		writeAscii(pdf, "trailer\n<< /Size " + offsets.size() + " /Root 1 0 R >>\n");
		writeAscii(pdf, "startxref\n" + xrefStart + "\n%%EOF\n");

		try (FileOutputStream fos = new FileOutputStream(outputFile)) {
			pdf.writeTo(fos);
		}
	}

	private static void writeAscii(ByteArrayOutputStream out, String s) throws IOException {
		out.write(s.getBytes(StandardCharsets.US_ASCII));
	}

	private static Point2D lerp(Point2D a, Point2D b, double t) {
		return new Point2D(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t);
	}

	private static double clamp(double v, double min, double max) {
		return Math.max(min, Math.min(max, v));
	}
}