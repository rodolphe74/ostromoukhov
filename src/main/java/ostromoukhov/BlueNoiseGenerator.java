package ostromoukhov;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class BlueNoiseGenerator {

	public record Point2D(double x, double y) {
	}

	private static final long MAX_PHASE1_NANOS = 15_000_000_000L; // 15 s
	private static final long MAX_PHASE2_NANOS = 20_000_000_000L; // 20 s

	private BlueNoiseGenerator() {
	}

	/**
	 * Génère des points à distribution "bruit bleu" (rejet de distance minimale +
	 * relaxation de Lloyd) accélérée par grille spatiale avec logs.
	 */
	public static List<Point2D> generate(int width, int height, int targetCount, int lloydIterations,
			boolean includeBorder, long seed) {
		if (width <= 0 || height <= 0 || targetCount <= 0) {
			System.out.println("[BlueNoise] Paramètres invalides ou vides -> 0 point.");
			return List.of();
		}

		long tStart = System.nanoTime();
		Random rng = new Random(seed);
		double area = (double) width * height;
		double radius = Math.sqrt(area / (targetCount * 1.45));

		System.out.printf("[BlueNoise] Début : %dx%d, target=%d, lloyd=%d, border=%s, seed=%d, radiusInit=%.2f%n",
				width, height, targetCount, lloydIterations, includeBorder, seed, radius);

		List<Point2D> points = new ArrayList<>(targetCount + 64);

		if (includeBorder) {
			int stepsX = Math.max(2, (int) Math.round(width / Math.max(8.0, radius * 1.2)));
			int stepsY = Math.max(2, (int) Math.round(height / Math.max(8.0, radius * 1.2)));
			for (int i = 0; i <= stepsX; i++) {
				double x = (i * (width - 1.0)) / stepsX;
				points.add(new Point2D(x, 0.0));
				points.add(new Point2D(x, height - 1.0));
			}
			for (int j = 1; j < stepsY; j++) {
				double y = (j * (height - 1.0)) / stepsY;
				points.add(new Point2D(0.0, y));
				points.add(new Point2D(width - 1.0, y));
			}
			System.out.printf("[BlueNoise] Bordure ajoutée : %d points.%n", points.size());
		}

		// Phase 1 : échantillonnage par exclusion de distance avec grille spatiale
		long p1Start = System.nanoTime();
		double currentRadius = Math.max(1.0, radius);
		SpatialGrid grid = new SpatialGrid(width, height, currentRadius);
		for (int i = 0; i < points.size(); i++) {
			grid.insert(i, points.get(i));
		}

		int attempts = 0;
		int maxAttempts = (int) Math.min((long) targetCount * 25L, 2_000_000L);
		int radiusShrinks = 0;
		String stopReason = "objectif atteint";

		while (points.size() < targetCount && attempts < maxAttempts) {
			attempts++;

			if ((attempts & 4095) == 0 && (System.nanoTime() - p1Start) > MAX_PHASE1_NANOS) {
				stopReason = "timeout phase 1 (15s)";
				break;
			}

			double x = rng.nextDouble() * (width - 1.0);
			double y = rng.nextDouble() * (height - 1.0);
			double r2 = currentRadius * currentRadius;

			if (!grid.hasNeighborWithinSq(points, x, y, currentRadius, r2)) {
				int idx = points.size();
				Point2D p = new Point2D(x, y);
				points.add(p);
				grid.insert(idx, p);
			}

			if (attempts % Math.max(2000, targetCount * 4) == 0) {
				currentRadius = Math.max(0.5, currentRadius * 0.85);
				radiusShrinks++;
				grid = rebuildGrid(width, height, currentRadius, points);
				System.out.printf("[BlueNoise] Phase 1 : %d/%d pts (tentatives=%d, shrink #%d, radius=%.2f, %.2fs)%n",
						points.size(), targetCount, attempts, radiusShrinks, currentRadius, elapsedSec(p1Start));
			}
		}

		if (points.size() < targetCount && attempts >= maxAttempts) {
			stopReason = "maxAttempts atteint (" + maxAttempts + ")";
		}

		System.out.printf("[BlueNoise] Fin phase 1 : %d pts en %.2fs (tentatives=%d, shrinks=%d, motif=%s)%n",
				points.size(), elapsedSec(p1Start), attempts, radiusShrinks, stopReason);

		// Phase 2 : relaxation de type Lloyd locale (grille spatiale)
		if (lloydIterations > 0 && points.size() > 1) {
			long p2Start = System.nanoTime();
			double influenceRadius = Math.max(2.0, radius * 2.2);
			double influence2 = influenceRadius * influenceRadius;

			for (int iter = 0; iter < lloydIterations; iter++) {
				if ((System.nanoTime() - p2Start) > MAX_PHASE2_NANOS) {
					System.out.printf("[BlueNoise] Phase 2 interrompue au tour %d/%d (timeout 20s).%n", iter,
							lloydIterations);
					break;
				}

				long iterStart = System.nanoTime();
				SpatialGrid lloydGrid = rebuildGrid(width, height, influenceRadius, points);
				List<Point2D> relaxed = new ArrayList<>(points.size());
				double step = Math.max(0.25, radius * 0.12 * (1.0 - (double) iter / Math.max(1, lloydIterations)));

				for (int i = 0; i < points.size(); i++) {
					Point2D pi = points.get(i);
					if (includeBorder && isOnBorder(pi, width, height)) {
						relaxed.add(pi);
						continue;
					}

					double[] force = lloydGrid.repulsionForce(points, i, pi, influenceRadius, influence2);
					double nx = clamp(pi.x + force[0] * step, 0.0, width - 1.0);
					double ny = clamp(pi.y + force[1] * step, 0.0, height - 1.0);
					relaxed.add(new Point2D(nx, ny));
				}

				points = relaxed;
				System.out.printf("[BlueNoise] Phase 2 (Lloyd) : iter %d/%d en %.2fs%n", iter + 1, lloydIterations,
						elapsedSec(iterStart));
			}
		}

		System.out.printf("[BlueNoise] Terminé : %d points en %.2fs total.%n", points.size(), elapsedSec(tStart));
		return points;
	}

	private static SpatialGrid rebuildGrid(int width, int height, double cellSize, List<Point2D> points) {
		SpatialGrid grid = new SpatialGrid(width, height, cellSize);
		for (int i = 0; i < points.size(); i++) {
			grid.insert(i, points.get(i));
		}
		return grid;
	}

	private static double elapsedSec(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000_000.0;
	}

	private static boolean isOnBorder(Point2D p, int width, int height) {
		return p.x <= 1e-6 || p.y <= 1e-6 || p.x >= width - 1.0 - 1e-6 || p.y >= height - 1.0 - 1e-6;
	}

	private static double clamp(double v, double min, double max) {
		return Math.max(min, Math.min(max, v));
	}

	private static final class SpatialGrid {
		private final double cellSize;
		private final int gridW;
		private final int gridH;
		private final List<Integer>[] buckets;

		@SuppressWarnings("unchecked")
		SpatialGrid(int width, int height, double cellSize) {
			this.cellSize = Math.max(1.0, cellSize);
			this.gridW = Math.max(1, (int) Math.ceil(width / this.cellSize));
			this.gridH = Math.max(1, (int) Math.ceil(height / this.cellSize));
			this.buckets = new ArrayList[this.gridW * this.gridH];
		}

		void insert(int index, Point2D p) {
			int gx = clampGrid(p.x, gridW);
			int gy = clampGrid(p.y, gridH);
			int cell = gy * gridW + gx;
			List<Integer> bucket = buckets[cell];
			if (bucket == null) {
				bucket = new ArrayList<>(4);
				buckets[cell] = bucket;
			}
			bucket.add(index);
		}

		boolean hasNeighborWithinSq(List<Point2D> points, double x, double y, double radius, double r2) {
			int gx = clampGrid(x, gridW);
			int gy = clampGrid(y, gridH);
			int searchRad = Math.max(1, (int) Math.ceil(radius / cellSize));

			int minX = Math.max(0, gx - searchRad);
			int maxX = Math.min(gridW - 1, gx + searchRad);
			int minY = Math.max(0, gy - searchRad);
			int maxY = Math.min(gridH - 1, gy + searchRad);

			for (int ny = minY; ny <= maxY; ny++) {
				int rowOffset = ny * gridW;
				for (int nx = minX; nx <= maxX; nx++) {
					List<Integer> bucket = buckets[rowOffset + nx];
					if (bucket == null) {
						continue;
					}
					for (int idx : bucket) {
						Point2D p = points.get(idx);
						double dx = p.x - x;
						double dy = p.y - y;
						if (dx * dx + dy * dy < r2) {
							return true;
						}
					}
				}
			}
			return false;
		}

		double[] repulsionForce(List<Point2D> points, int selfIdx, Point2D pi, double influenceRadius,
				double influence2) {
			int gx = clampGrid(pi.x, gridW);
			int gy = clampGrid(pi.y, gridH);
			int searchRad = Math.max(1, (int) Math.ceil(influenceRadius / cellSize));

			int minX = Math.max(0, gx - searchRad);
			int maxX = Math.min(gridW - 1, gx + searchRad);
			int minY = Math.max(0, gy - searchRad);
			int maxY = Math.min(gridH - 1, gy + searchRad);

			double fx = 0.0;
			double fy = 0.0;

			for (int ny = minY; ny <= maxY; ny++) {
				int rowOffset = ny * gridW;
				for (int nx = minX; nx <= maxX; nx++) {
					List<Integer> bucket = buckets[rowOffset + nx];
					if (bucket == null) {
						continue;
					}
					for (int j : bucket) {
						if (j == selfIdx) {
							continue;
						}
						Point2D pj = points.get(j);
						double dx = pi.x - pj.x;
						double dy = pi.y - pj.y;
						double dist2 = dx * dx + dy * dy;
						if (dist2 > 1e-9 && dist2 < influence2) {
							double dist = Math.sqrt(dist2);
							double weight = (1.0 - dist / influenceRadius) / dist;
							fx += dx * weight;
							fy += dy * weight;
						}
					}
				}
			}
			return new double[] { fx, fy };
		}

		private int clampGrid(double coord, int max) {
			int c = (int) (coord / cellSize);
			if (c < 0)
				return 0;
			if (c >= max)
				return max - 1;
			return c;
		}
	}
}