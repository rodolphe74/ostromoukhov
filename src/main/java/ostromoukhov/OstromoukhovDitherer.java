package ostromoukhov;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import ostromoukhov.BlueNoiseGenerator.Point2D;
import ostromoukhov.DelaunayTriangulator.EdgeKey;
import ostromoukhov.DelaunayTriangulator.Triangle;
import ostromoukhov.DelaunayTriangulator.Triangulation;

public final class OstromoukhovDitherer {

	public static final double MAX_K = 2.0 / 3.0;
	private static final double EPS_K = 1e-6;

	public enum EdgeSymmetryMode {
		AVERAGE, MIN, MAX
	}

	private OstromoukhovDitherer() {
	}

	/**
	 * Calcule k pour un triangle à partir du gris moyen g in [0,1] (0 = noir, 1 =
	 * blanc) des pixels/points inclus dans le triangle.
	 */
	public static double computeKForTriangle(Triangle tri, List<Point2D> points, double[][] grayImage,
			double fallbackGray) {
		int h = grayImage.length;
		int w = grayImage[0].length;

		Point2D a = points.get(tri.a);
		Point2D b = points.get(tri.b);
		Point2D c = points.get(tri.c);

		int minX = Math.max(0, (int) Math.floor(Math.min(a.x(), Math.min(b.x(), c.x()))));
		int maxX = Math.min(w - 1, (int) Math.ceil(Math.max(a.x(), Math.max(b.x(), c.x()))));
		int minY = Math.max(0, (int) Math.floor(Math.min(a.y(), Math.min(b.y(), c.y()))));
		int maxY = Math.min(h - 1, (int) Math.ceil(Math.max(a.y(), Math.max(b.y(), c.y()))));

		double sumGray = 0.0;
		int count = 0;

		for (int y = minY; y <= maxY; y++) {
			double py = y + 0.5;
			for (int x = minX; x <= maxX; x++) {
				double px = x + 0.5;
				if (pointInTriangle(px, py, a, b, c)) {
					sumGray += grayImage[y][x];
					count++;
				}
			}
		}

		double g = (count > 0) ? (sumGray / count) : fallbackGray;
		g = clamp(g, 0.0, 1.0);
		return grayToK(g);
	}

	/**
	 * Inversion continue monotone g -> k in [0, 2/3] : - g >= 0.25 : 1 - g = 3 k^2
	 * => k = sqrt((1 - g) / 3) (sans chevauchement, k <= 0.5) - g < 0.25 : raccord
	 * continu jusqu'à k = 2/3 en g = 0
	 */
	public static double grayToK(double g) {
		g = clamp(g, 0.0, 1.0);
		if (g >= 0.25) {
			return Math.sqrt((1.0 - g) / 3.0);
		}
		double kAtQuarter = Math.sqrt(0.75 / 3.0); // 0.5
		double t = (0.25 - g) / 0.25; // 0 -> 1 quand g : 0.25 -> 0
		return kAtQuarter + (MAX_K - kAtQuarter) * t;
	}

	/**
	 * Symétrise k sur chaque arête partagée entre triangles adjacents.
	 */
	public static Map<EdgeKey, Double> symmetrizeEdgeK(Triangulation triangulation, double[] triangleK,
			EdgeSymmetryMode mode) {
		Map<EdgeKey, Double> edgeK = new HashMap<>();
		for (Map.Entry<EdgeKey, List<Integer>> entry : triangulation.edgeToTriangles().entrySet()) {
			List<Integer> adj = entry.getValue();
			if (adj.size() == 1) {
				edgeK.put(entry.getKey(), clamp(triangleK[adj.get(0)], 0.0, MAX_K));
			} else if (adj.size() >= 2) {
				double k1 = triangleK[adj.get(0)];
				double k2 = triangleK[adj.get(1)];
				double sym = switch (mode) {
				case AVERAGE -> 0.5 * (k1 + k2);
				case MIN -> Math.min(k1, k2);
				case MAX -> Math.max(k1, k2);
				};
				edgeK.put(entry.getKey(), clamp(sym, 0.0, MAX_K));
			}
		}
		return edgeK;
	}

	/**
	 * Calcule la carte des k symétrisés par arête (partagée entre PNG et PDF).
	 */
	public static Map<EdgeKey, Double> computeEdgeKMap(double[][] grayImage, Triangulation triangulation,
			EdgeSymmetryMode symmetryMode) {
		int h = grayImage.length;
		int w = grayImage[0].length;
		List<Point2D> pts = triangulation.points();
		List<Triangle> tris = triangulation.triangles();

		double[] triangleK = new double[tris.size()];
		for (int i = 0; i < tris.size(); i++) {
			Triangle t = tris.get(i);
			double cx = (pts.get(t.a).x() + pts.get(t.b).x() + pts.get(t.c).x()) / 3.0;
			double cy = (pts.get(t.a).y() + pts.get(t.b).y() + pts.get(t.c).y()) / 3.0;
			double fallback = grayImage[clampInt((int) cy, 0, h - 1)][clampInt((int) cx, 0, w - 1)];
			triangleK[i] = computeKForTriangle(t, pts, grayImage, fallback);
		}

		return symmetrizeEdgeK(triangulation, triangleK, symmetryMode);
	}

	public static boolean isFullBlackTriangle(double kAB, double kBC, double kCA) {
		return kAB >= MAX_K - EPS_K && kBC >= MAX_K - EPS_K && kCA >= MAX_K - EPS_K;
	}

	/**
	 * Produit une image binaire (0 = noir, 1 = blanc) en tronquant chaque coin de
	 * triangle le long de ses arêtes incidentes avec le k symétrisé de l'arête.
	 */
	public static int[][] dither(double[][] grayImage, Triangulation triangulation, EdgeSymmetryMode symmetryMode) {
		int h = grayImage.length;
		int w = grayImage[0].length;
		int[][] output = new int[h][w];
		for (int y = 0; y < h; y++) {
			Arrays.fill(output[y], 1); // fond blanc par défaut
		}

		List<Point2D> pts = triangulation.points();
		List<Triangle> tris = triangulation.triangles();
		Map<EdgeKey, Double> edgeK = computeEdgeKMap(grayImage, triangulation, symmetryMode);

		for (Triangle t : tris) {
			Point2D a = pts.get(t.a);
			Point2D b = pts.get(t.b);
			Point2D c = pts.get(t.c);

			double kAB = clamp(edgeK.getOrDefault(new EdgeKey(t.a, t.b), 0.25), 0.0, MAX_K);
			double kBC = clamp(edgeK.getOrDefault(new EdgeKey(t.b, t.c), 0.25), 0.0, MAX_K);
			double kCA = clamp(edgeK.getOrDefault(new EdgeKey(t.c, t.a), 0.25), 0.0, MAX_K);

			if (isFullBlackTriangle(kAB, kBC, kCA)) {
				rasterizeFilledPolygon(output, List.of(a, b, c), 0);
				continue;
			}

			// Coin A : tronqué à kAB sur AB et kCA sur AC
			Point2D aAB = lerp(a, b, kAB);
			Point2D aAC = lerp(a, c, kCA);
			rasterizeFilledPolygon(output, List.of(a, aAB, aAC), 0);

			// Coin B : tronqué à kAB sur BA et kBC sur BC
			Point2D bBA = lerp(b, a, kAB);
			Point2D bBC = lerp(b, c, kBC);
			rasterizeFilledPolygon(output, List.of(b, bBA, bBC), 0);

			// Coin C : tronqué à kCA sur CA et kBC sur CB
			Point2D cCA = lerp(c, a, kCA);
			Point2D cCB = lerp(c, b, kBC);
			rasterizeFilledPolygon(output, List.of(c, cCA, cCB), 0);
		}

		return output;
	}

	private static void rasterizeFilledPolygon(int[][] img, List<Point2D> poly, int value) {
		int h = img.length;
		int w = img[0].length;
		double minX = Double.POSITIVE_INFINITY, maxX = Double.NEGATIVE_INFINITY;
		double minY = Double.POSITIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
		for (Point2D p : poly) {
			minX = Math.min(minX, p.x());
			maxX = Math.max(maxX, p.x());
			minY = Math.min(minY, p.y());
			maxY = Math.max(maxY, p.y());
		}
		int x0 = Math.max(0, (int) Math.floor(minX));
		int x1 = Math.min(w - 1, (int) Math.ceil(maxX));
		int y0 = Math.max(0, (int) Math.floor(minY));
		int y1 = Math.min(h - 1, (int) Math.ceil(maxY));

		for (int y = y0; y <= y1; y++) {
			double py = y + 0.5;
			for (int x = x0; x <= x1; x++) {
				double px = x + 0.5;
				if (pointInPolygon(px, py, poly)) {
					img[y][x] = value;
				}
			}
		}
	}

	private static boolean pointInPolygon(double px, double py, List<Point2D> poly) {
		boolean inside = false;
		for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++) {
			Point2D pi = poly.get(i);
			Point2D pj = poly.get(j);
			boolean intersect = ((pi.y() > py) != (pj.y() > py))
					&& (px < (pj.x() - pi.x()) * (py - pi.y()) / ((pj.y() - pi.y()) + 1e-15) + pi.x());
			if (intersect) {
				inside = !inside;
			}
		}
		return inside;
	}

	private static boolean pointInTriangle(double px, double py, Point2D a, Point2D b, Point2D c) {
		double d1 = sign(px, py, a, b);
		double d2 = sign(px, py, b, c);
		double d3 = sign(px, py, c, a);
		boolean hasNeg = (d1 < 0) || (d2 < 0) || (d3 < 0);
		boolean hasPos = (d1 > 0) || (d2 > 0) || (d3 > 0);
		return !(hasNeg && hasPos);
	}

	private static double sign(double px, double py, Point2D a, Point2D b) {
		return (px - b.x()) * (a.y() - b.y()) - (a.x() - b.x()) * (py - b.y());
	}

	private static Point2D lerp(Point2D a, Point2D b, double t) {
		return new Point2D(a.x() + (b.x() - a.x()) * t, a.y() + (b.y() - a.y()) * t);
	}

	private static double clamp(double v, double min, double max) {
		return Math.max(min, Math.min(max, v));
	}

	private static int clampInt(int v, int min, int max) {
		return Math.max(min, Math.min(max, v));
	}
}