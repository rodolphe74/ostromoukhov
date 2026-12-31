package ostromoukhov;

import ostromoukhov.BlueNoiseGenerator.Point2D;
import ostromoukhov.DelaunayTriangulator.Triangulation;
import ostromoukhov.OstromoukhovDitherer.EdgeSymmetryMode;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;

public final class Main {

	public static void main(String[] args) throws IOException {
		if (args.length < 2) {
			System.err.println(
					"Usage: java ostromoukhov.Main <input.png> <output.png> [points] [lloydIter] [symmetryMode] [seed] [wireframe] [contrast] [gamma] [zoomPct] [output.pdf]");
			System.err.println("  symmetryMode : AVERAGE | MIN | MAX (défaut: AVERAGE)");
			System.err.println("  wireframe    : true | false (défaut: false)");
			System.err.println("  contrast     : facteur de contraste >= 1.0 (défaut: 1.00)");
			System.err.println("  gamma        : gamma tonal > 0 (défaut: 1.00, >1 assombrit les tons moyens/sombres)");
			System.err.println("  zoomPct      : zoom en % avant traitement > 0 (défaut: 100)");
			System.err.println("  output.pdf   : chemin PDF optionnel (défaut: <output.png> avec extension .pdf)");
			System.exit(1);
		}

		File inputFile = new File(args[0]);
		File outputPngFile = new File(args[1]);

		int targetPoints = args.length >= 3 ? Integer.parseInt(args[2]) : 2500;
		int lloydIterations = args.length >= 4 ? Integer.parseInt(args[3]) : 3;
		EdgeSymmetryMode symmetryMode = args.length >= 5 ? EdgeSymmetryMode.valueOf(args[4].toUpperCase())
				: EdgeSymmetryMode.AVERAGE;
		long seed = args.length >= 6 ? Long.parseLong(args[5]) : 42L;
		boolean drawWireframe = args.length >= 7 && Boolean.parseBoolean(args[6]);
		double contrast = args.length >= 8 ? Double.parseDouble(args[7]) : 1.00;
		double gamma = args.length >= 9 ? Double.parseDouble(args[8]) : 1.00;
		double zoomPct = args.length >= 10 ? Double.parseDouble(args[9]) : 100.0;
		File outputPdfFile = args.length >= 11 ? new File(args[10]) : replaceExtension(outputPngFile, ".pdf");

		if (zoomPct <= 0.0 || !Double.isFinite(zoomPct)) {
			throw new IllegalArgumentException("zoomPct doit être strictement positif : " + zoomPct);
		}

		BufferedImage input = ImageIO.read(inputFile);
		if (input == null) {
			throw new IOException("Impossible de lire l'image : " + inputFile.getAbsolutePath());
		}

		BufferedImage workingInput = zoomImage(input, zoomPct / 100.0);
		int width = workingInput.getWidth();
		int height = workingInput.getHeight();

		// 0. Conversion niveaux de gris + étirement des niveaux (8% noir / 92% blanc) +
		// contraste/gamma
		double[][] grayImage = toGrayscale(workingInput);
		enhanceContrast(grayImage, 0.08, 0.92, contrast, gamma);

		// 1. Génération du bruit bleu
		List<Point2D> points = BlueNoiseGenerator.generate(width, height, targetPoints, lloydIterations, true, seed);

		// 2. Triangulation de Delaunay
		Triangulation triangulation = DelaunayTriangulator.triangulate(points);

		// 3. Tramage avec symétrisation de k sur les arêtes partagées
		int[][] dithered = OstromoukhovDitherer.dither(grayImage, triangulation, symmetryMode);

		// 4a. Export PNG 1-bit / N&B
		BufferedImage output = toBufferedImage(dithered);
		File parentPng = outputPngFile.getParentFile();
		if (parentPng != null) {
			parentPng.mkdirs();
		}
		if (!ImageIO.write(output, "png", outputPngFile)) {
			throw new IOException("Échec de l'écriture PNG : " + outputPngFile.getAbsolutePath());
		}

		// 4b. Export PDF vectoriel
		VectorPdfExporter.exportPdf(outputPdfFile, grayImage, triangulation, symmetryMode, drawWireframe);

		System.out.printf(
				"OK -> PNG: %s | PDF: %s (%dx%d, zoom=%.1f%%, %d points, %d triangles, mode=%s, contrast=%.2f, gamma=%.2f, wireframe=%s)%n",
				outputPngFile.getPath(), outputPdfFile.getPath(), width, height, zoomPct, triangulation.points()
					.size(),
				triangulation.triangles()
					.size(),
				symmetryMode, contrast, gamma, drawWireframe);
	}

	private static BufferedImage zoomImage(BufferedImage source, double zoomFactor) {
		if (Math.abs(zoomFactor - 1.0) < 1e-9) {
			return source;
		}
		int targetW = Math.max(1, (int) Math.round(source.getWidth() * zoomFactor));
		int targetH = Math.max(1, (int) Math.round(source.getHeight() * zoomFactor));

		BufferedImage resized = new BufferedImage(targetW, targetH, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g2 = resized.createGraphics();
		try {
			g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			g2.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
			g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g2.drawImage(source, 0, 0, targetW, targetH, null);
		} finally {
			g2.dispose();
		}
		return resized;
	}

	/**
	 * Étire la plage dynamique entre blackPoint et whitePoint, applique un
	 * contraste linéaire autour de 0.5 puis une correction gamma (0 = noir, 1 =
	 * blanc).
	 */
	@SuppressWarnings("unused")
	private static void enhanceContrast(double[][] gray, double blackPoint, double whitePoint, double contrast,
			double gamma) {
		double span = Math.max(1e-6, whitePoint - blackPoint);
		for (int y = 0; y < gray.length; y++) {
			for (int x = 0; x < gray[0].length; x++) {
				// 1. Étirement noir/blanc pour éliminer le voile gris des extrêmes
				double v = (gray[y][x] - blackPoint) / span;
				v = clamp01(v);

				// 2. Contraste autour du gris moyen 0.5
				v = 0.5 + (v - 0.5) * contrast;
				v = clamp01(v);

				// 3. Courbe gamma (> 1.0 renforce les noirs, < 1.0 éclaircit)
				v = Math.pow(v, gamma);
				gray[y][x] = clamp01(v);
			}
		}
	}

	private static double clamp01(double v) {
		return Math.max(0.0, Math.min(1.0, v));
	}

	private static File replaceExtension(File file, String newExt) {
		String path = file.getPath();
		int dot = path.lastIndexOf('.');
		String base = (dot > path.lastIndexOf(File.separatorChar)) ? path.substring(0, dot) : path;
		return new File(base + newExt);
	}

	private static double[][] toGrayscale(BufferedImage img) {
		int w = img.getWidth();
		int h = img.getHeight();
		double[][] gray = new double[h][w];

		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				int argb = img.getRGB(x, y);
				int r = (argb >> 16) & 0xFF;
				int g = (argb >> 8) & 0xFF;
				int b = argb & 0xFF;
				// Luminance Rec. 709 / sRGB standard (0 = noir, 1 = blanc)
				double lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0;
				gray[y][x] = clamp01(lum);
			}
		}
		return gray;
	}

	private static BufferedImage toBufferedImage(int[][] dithered) {
		int h = dithered.length;
		int w = dithered[0].length;
		BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_BYTE_BINARY);

		for (int y = 0; y < h; y++) {
			for (int x = 0; x < w; x++) {
				// Convention de OstromoukhovDitherer : 0 = noir, 1 = blanc
				int rgb = (dithered[y][x] == 0) ? 0xFF000000 : 0xFFFFFFFF;
				out.setRGB(x, y, rgb);
			}
		}
		return out;
	}
}