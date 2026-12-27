package dev.guilhermecosta.pulse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Forwards TCP connections to a server and can cut them, to simulate that server going down. */
class TcpProxy implements AutoCloseable {

	private final ServerSocket listener;
	private final String host;
	private final int port;
	private final Set<Socket> open = ConcurrentHashMap.newKeySet();
	private volatile boolean down;

	TcpProxy(String host, int port) {
		this.host = host;
		this.port = port;
		try {
			this.listener = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		Thread.startVirtualThread(this::acceptLoop);
	}

	int port() {
		return listener.getLocalPort();
	}

	/** Drops every open connection and refuses new ones until {@link #restore()}. */
	void cut() {
		down = true;
		open.forEach(TcpProxy::closeQuietly);
	}

	void restore() {
		down = false;
	}

	@Override
	public void close() throws IOException {
		cut();
		listener.close();
	}

	private void acceptLoop() {
		while (!listener.isClosed()) {
			try {
				var client = listener.accept();
				if (down) {
					closeQuietly(client);
					continue;
				}
				var server = new Socket(host, port);
				open.add(client);
				open.add(server);
				Thread.startVirtualThread(() -> pump(client, server));
				Thread.startVirtualThread(() -> pump(server, client));
				if (down) {
					cut(); // the cut happened while this connection was being set up
				}
			}
			catch (IOException ex) {
				// Listener closed, or the server refused: the client sees a dropped connection.
			}
		}
	}

	private void pump(Socket from, Socket to) {
		try {
			from.getInputStream().transferTo(to.getOutputStream());
		}
		catch (IOException ex) {
			// Cut or closed.
		}
		finally {
			closeQuietly(from);
			closeQuietly(to);
			open.remove(from);
			open.remove(to);
		}
	}

	private static void closeQuietly(Socket socket) {
		try {
			socket.close();
		}
		catch (IOException ex) {
			// Nothing left to do.
		}
	}

}
