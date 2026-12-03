package neon.dev.neonpk.core.agent;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.Random;

/**
 * A small multi-layer perceptron, written out by hand.
 *
 * <p>No dependency, no native code, no GPU: the network is a few thousand weights and is
 * evaluated once per search node, so plain arrays are both fast enough and something that
 * can ship inside a mod jar.
 *
 * <p>It exposes its parameters as one flat vector, which is what the evolutionary trainer
 * works on, and also supports ordinary backpropagation for fitting the heuristic to routes
 * the search has already found.
 */
public final class Mlp {

	private final int[] layerSizes;
	private final double[][] weights;
	private final double[][] biases;
	private final double[][] activations;
	/** Pre-activation values, kept for backpropagation. */
	private final double[][] sums;
	private final double[][] deltas;

	public Mlp(int... layerSizes) {
		if (layerSizes.length < 2) {
			throw new IllegalArgumentException("a network needs at least an input and an output layer");
		}
		this.layerSizes = layerSizes.clone();
		int layers = layerSizes.length - 1;
		this.weights = new double[layers][];
		this.biases = new double[layers][];
		this.activations = new double[layerSizes.length][];
		this.sums = new double[layers][];
		this.deltas = new double[layers][];

		this.activations[0] = new double[layerSizes[0]];
		for (int i = 0; i < layers; i++) {
			weights[i] = new double[layerSizes[i] * layerSizes[i + 1]];
			biases[i] = new double[layerSizes[i + 1]];
			activations[i + 1] = new double[layerSizes[i + 1]];
			sums[i] = new double[layerSizes[i + 1]];
			deltas[i] = new double[layerSizes[i + 1]];
		}
	}

	public int inputSize() {
		return layerSizes[0];
	}

	public int outputSize() {
		return layerSizes[layerSizes.length - 1];
	}

	public int[] layerSizes() {
		return layerSizes.clone();
	}

	/** He-style initialisation, which keeps the signal alive through the hidden layers. */
	public void randomise(Random random) {
		for (int layer = 0; layer < weights.length; layer++) {
			double scale = Math.sqrt(2.0 / layerSizes[layer]);
			for (int i = 0; i < weights[layer].length; i++) {
				weights[layer][i] = random.nextGaussian() * scale;
			}
			java.util.Arrays.fill(biases[layer], 0.0);
		}
	}

	/**
	 * Runs the network. Hidden layers use tanh, the output layer is linear, so a head can
	 * represent a signed correction without being squashed.
	 */
	public double[] forward(double[] input) {
		if (input.length != layerSizes[0]) {
			throw new IllegalArgumentException(
				"expected " + layerSizes[0] + " inputs, got " + input.length);
		}
		System.arraycopy(input, 0, activations[0], 0, input.length);

		for (int layer = 0; layer < weights.length; layer++) {
			int inSize = layerSizes[layer];
			int outSize = layerSizes[layer + 1];
			double[] in = activations[layer];
			double[] out = activations[layer + 1];
			double[] sum = sums[layer];
			double[] w = weights[layer];
			double[] b = biases[layer];
			boolean last = layer == weights.length - 1;

			for (int o = 0; o < outSize; o++) {
				double total = b[o];
				int base = o * inSize;
				for (int i = 0; i < inSize; i++) {
					total += w[base + i] * in[i];
				}
				sum[o] = total;
				out[o] = last ? total : Math.tanh(total);
			}
		}

		return activations[activations.length - 1];
	}

	// ------------------------------------------------------- flat parameters

	public int parameterCount() {
		int total = 0;
		for (int layer = 0; layer < weights.length; layer++) {
			total += weights[layer].length + biases[layer].length;
		}
		return total;
	}

	public void readParameters(double[] out) {
		int at = 0;
		for (int layer = 0; layer < weights.length; layer++) {
			System.arraycopy(weights[layer], 0, out, at, weights[layer].length);
			at += weights[layer].length;
			System.arraycopy(biases[layer], 0, out, at, biases[layer].length);
			at += biases[layer].length;
		}
	}

	public void writeParameters(double[] in) {
		int at = 0;
		for (int layer = 0; layer < weights.length; layer++) {
			System.arraycopy(in, at, weights[layer], 0, weights[layer].length);
			at += weights[layer].length;
			System.arraycopy(in, at, biases[layer], 0, biases[layer].length);
			at += biases[layer].length;
		}
	}

	public Mlp copy() {
		Mlp copy = new Mlp(layerSizes);
		double[] parameters = new double[parameterCount()];
		readParameters(parameters);
		copy.writeParameters(parameters);
		return copy;
	}

	// ------------------------------------------------------- backpropagation

	/**
	 * One gradient step on squared error against {@code targets}.
	 *
	 * @return the loss before the update, so training can be watched
	 */
	public double train(double[] input, double[] targets, double learningRate) {
		double[] output = forward(input);
		int lastLayer = weights.length - 1;

		double loss = 0.0;
		for (int o = 0; o < output.length; o++) {
			double error = output[o] - targets[o];
			loss += error * error;
			// Linear output layer, so the derivative is 1.
			deltas[lastLayer][o] = error;
		}

		for (int layer = lastLayer - 1; layer >= 0; layer--) {
			int outSize = layerSizes[layer + 1];
			int nextSize = layerSizes[layer + 2];
			for (int o = 0; o < outSize; o++) {
				double total = 0.0;
				for (int n = 0; n < nextSize; n++) {
					total += weights[layer + 1][n * outSize + o] * deltas[layer + 1][n];
				}
				double activation = activations[layer + 1][o];
				deltas[layer][o] = total * (1.0 - activation * activation);
			}
		}

		for (int layer = 0; layer < weights.length; layer++) {
			int inSize = layerSizes[layer];
			int outSize = layerSizes[layer + 1];
			double[] in = activations[layer];
			for (int o = 0; o < outSize; o++) {
				double delta = deltas[layer][o] * learningRate;
				int base = o * inSize;
				for (int i = 0; i < inSize; i++) {
					weights[layer][base + i] -= delta * in[i];
				}
				biases[layer][o] -= delta;
			}
		}

		return loss * 0.5;
	}

	// ------------------------------------------------------------ persistence

	private static final int MAGIC = 0x4E50_4B31; // "NPK1"

	public void write(DataOutputStream out) throws IOException {
		out.writeInt(MAGIC);
		out.writeInt(layerSizes.length);
		for (int size : layerSizes) {
			out.writeInt(size);
		}
		double[] parameters = new double[parameterCount()];
		readParameters(parameters);
		for (double parameter : parameters) {
			out.writeFloat((float) parameter);
		}
	}

	public static Mlp read(DataInputStream in) throws IOException {
		int magic = in.readInt();
		if (magic != MAGIC) {
			throw new IOException("not a NeonPK network file");
		}
		int layerCount = in.readInt();
		if (layerCount < 2 || layerCount > 16) {
			throw new IOException("implausible layer count: " + layerCount);
		}
		int[] sizes = new int[layerCount];
		for (int i = 0; i < layerCount; i++) {
			sizes[i] = in.readInt();
			if (sizes[i] < 1 || sizes[i] > 1 << 16) {
				throw new IOException("implausible layer size: " + sizes[i]);
			}
		}
		Mlp mlp = new Mlp(sizes);
		double[] parameters = new double[mlp.parameterCount()];
		for (int i = 0; i < parameters.length; i++) {
			parameters[i] = in.readFloat();
		}
		mlp.writeParameters(parameters);
		return mlp;
	}
}
