package ostromoukhov;

import ostromoukhov.BlueNoiseGenerator.Point2D;

import java.util.*;

public final class DelaunayTriangulator {

	public record EdgeKey(int a, int b) {
		public EdgeKey {
			if (a > b) {
				int tmp = a;
				a = b;
				b = tmp;
			}
		}
	}

	public static final class Triangle {
		public final int id;
		public final int a;
		public final int b;
		public final int c;

		public Triangle(int id, int a, int b, int c) {
			this.id = id;
			this.a = a;
			this.b = b;
			this.c = c;
		}

		public List<EdgeKey> edges() {
			return List.of(new EdgeKey(a, b), new EdgeKey(b, c), new EdgeKey(c, a));
		}

		public boolean hasVertex(int v) {
			return a == v || b == v || c == v;
		}
	}

	public record Triangulation(List<Point2D> points, List<Triangle> triangles,
			Map<EdgeKey, List<Integer>> edgeToTriangles) {
	}

	private DelaunayTriangulator() {
	}

	public static Triangulation triangulate(List<Point2D> inputPoints) {
		if (inputPoints == null || inputPoints.size() < 3) {
			System.out.println("[Delaunay] Moins de 3 points -> triangulation vide.");
			return new Triangulation(List.of(), List.of(), Map.of());
		}

		long tStart = System.nanoTime();

		// Tri spatial simple (X puis Y) pour réduire la taille des cavités
		// Bowyer-Watson
		List<Point2D> points = new ArrayList<>(inputPoints);
		points.sort((p1, p2) -> {
			int cx = Double.compare(p1.x(), p2.x());
			return (cx != 0) ? cx : Double.compare(p1.y(), p2.y());
		});

		int n = points.size();
		System.out.printf("[Delaunay] Début Bowyer-Watson (trié) sur %d points.%n", n);

		double minX = points.get(0).x(), maxX = points.get(0).x();
		double minY = points.get(0).y(), maxY = points.get(0).y();
		for (Point2D p : points) {
			if (p.x() < minX)
				minX = p.x();
			if (p.x() > maxX)
				maxX = p.x();
			if (p.y() < minY)
				minY = p.y();
			if (p.y() > maxY)
				maxY = p.y();
		}

		double dx = maxX - minX;
		double dy = maxY - minY;
		double delta = Math.max(dx, dy) * 20.0 + 1000.0;
		double midX = (minX + maxX) * 0.5;
		double midY = (minY + maxY) * 0.5;

		// Super-triangle englobant largement tous les points (CCW)
		int s0 = n;
		int s1 = n + 1;
		int s2 = n + 2;
		points.add(new Point2D(midX - 2.0 * delta, midY - delta));
		points.add(new Point2D(midX + 2.0 * delta, midY - delta));
		points.add(new Point2D(midX, midY + 2.0 * delta));

		List<Triangle> mesh = new ArrayList<>(Math.max(64, n * 2));
		mesh.add(new Triangle(0, s0, s1, s2));

		int logStep = Math.max(500, n / 10);
		long lastLog = tStart;
		int maxBadCount = 0;

		for (int pIdx = 0; pIdx < n; pIdx++) {
			Point2D p = points.get(pIdx);

			int mSize = mesh.size();
			boolean[] isBad = new boolean[mSize];
			int badCount = 0;

			for (int i = 0; i < mSize; i++) {
				if (inCircumcircleCCW(points, mesh.get(i), p)) {
					isBad[i] = true;
					badCount++;
				}
			}
			if (badCount > maxBadCount) {
				maxBadCount = badCount;
			}

			Map<EdgeKey, Integer> edgeCounts = new HashMap<>(Math.max(16, badCount * 3));
			List<int[]> cavityEdges = new ArrayList<>(badCount * 3);

			for (int i = 0; i < mSize; i++) {
				if (!isBad[i]) {
					continue;
				}
				Triangle t = mesh.get(i);
				int[][] triEdges = { { t.a, t.b }, { t.b, t.c }, { t.c, t.a } };
				for (int[] e : triEdges) {
					EdgeKey key = new EdgeKey(e[0], e[1]);
					edgeCounts.merge(key, 1, Integer::sum);
					cavityEdges.add(e);
				}
			}

			List<Triangle> nextMesh = new ArrayList<>(mSize - badCount + cavityEdges.size());
			for (int i = 0; i < mSize; i++) {
				if (!isBad[i]) {
					nextMesh.add(mesh.get(i));
				}
			}

			for (int[] e : cavityEdges) {
				EdgeKey key = new EdgeKey(e[0], e[1]);
				if (edgeCounts.getOrDefault(key, 0) == 1) {
					Triangle nt = ensureCCW(points, e[0], e[1], pIdx);
					if (nt != null) {
						nextMesh.add(nt);
					}
				}
			}
			mesh = nextMesh;

			if ((pIdx + 1) % logStep == 0 || pIdx == n - 1) {
				long now = System.nanoTime();
				System.out.printf("[Delaunay] %d/%d pts (%.1f%%) | mesh=%d | lastBad=%d (max=%d) | %.2fs (+%.2fs)%n",
						pIdx + 1, n, (100.0 * (pIdx + 1)) / n, mesh.size(), badCount, maxBadCount, elapsedSec(tStart),
						elapsedSec(lastLog));
				lastLog = now;
			}
		}

		List<Triangle> finalTriangles = new ArrayList<>(mesh.size());
		Map<EdgeKey, List<Integer>> edgeToTriangles = new HashMap<>(mesh.size() * 2);

		int nextId = 0;
		for (Triangle t : mesh) {
			if (t.hasVertex(s0) || t.hasVertex(s1) || t.hasVertex(s2)) {
				continue;
			}
			if (area2(points.get(t.a), points.get(t.b), points.get(t.c)) <= 1e-12) {
				continue;
			}
			Triangle indexed = new Triangle(nextId, t.a, t.b, t.c);
			finalTriangles.add(indexed);
			for (EdgeKey ek : indexed.edges()) {
				edgeToTriangles.computeIfAbsent(ek, k -> new ArrayList<>(2)).add(nextId);
			}
			nextId++;
		}

		System.out.printf("[Delaunay] Terminé en %.2fs : %d triangles, %d arêtes.%n", elapsedSec(tStart),
				finalTriangles.size(), edgeToTriangles.size());

		List<Point2D> originalPoints = points.subList(0, n);
		return new Triangulation(originalPoints, finalTriangles, edgeToTriangles);
	}

	private static Triangle ensureCCW(List<Point2D> pts, int a, int b, int c) {
		Point2D pa = pts.get(a);
		Point2D pb = pts.get(b);
		Point2D pc = pts.get(c);
		double cross = (pb.x() - pa.x()) * (pc.y() - pa.y()) - (pb.y() - pa.y()) * (pc.x() - pa.x());
		if (Math.abs(cross) <= 1e-12) {
			return null;
		}
		return cross > 0 ? new Triangle(0, a, b, c) : new Triangle(0, a, c, b);
	}

	private static boolean inCircumcircleCCW(List<Point2D> pts, Triangle t, Point2D p) {
		Point2D a = pts.get(t.a);
		Point2D b = pts.get(t.b);
		Point2D c = pts.get(t.c);

		double ax = a.x() - p.x(), ay = a.y() - p.y();
		double bx = b.x() - p.x(), by = b.y() - p.y();
		double cx = c.x() - p.x(), cy = c.y() - p.y();

		double det = (ax * ax + ay * ay) * (bx * cy - by * cx) - (bx * bx + by * by) * (ax * cy - ay * cx)
				+ (cx * cx + cy * cy) * (ax * by - ay * bx);

		return det > 1e-12;
	}

	private static double area2(Point2D a, Point2D b, Point2D c) {
		return Math.abs((b.x() - a.x()) * (c.y() - a.y()) - (b.y() - a.y()) * (c.x() - a.x()));
	}

	private static double elapsedSec(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000_000.0;
	}
}