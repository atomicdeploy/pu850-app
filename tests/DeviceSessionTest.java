package com.pandcaspian.indicator.utils;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/** Host-only test. Exercises the transport with synthetic data on IPv4 loopback. */
public final class DeviceSessionTest {
	private static void check(boolean ok) {
		if (!ok) throw new AssertionError();
	}

	private static void rejected(Runnable action) {
		try {
			action.run();
			throw new AssertionError("Unexpected authorization");
		} catch (IllegalArgumentException expected) {
			// Must be rejected before attempting to open a connection.
		}
	}

	public static void main(String[] args) throws Exception {
		for (String address : new String[]{null, "", "host:", "host:0", "host:65536",
				"user@host", "host/path", "host?query", "host#fragment", "http://host"}) {
			check(!DeviceSession.validAddress(address));
		}
		check(DeviceSession.validAddress("pu850.local"));
		check(DeviceSession.validAddress("192.0.2.1:8080"));
		for (int level = 0; level <= 255; level++) {
			check(DeviceSession.validLevel(level) == (level >= 1 && level <= 27));
			check(!DeviceSession.canManage(level, false));
			check(DeviceSession.canManage(level, true) == (level == 21 || level == 26 || level == 27));
		}
		check(DeviceSession.validPassword("a".repeat(15)));
		check(!DeviceSession.validPassword("a".repeat(16)));
		check(!DeviceSession.validPassword("abc\n"));
		check(!DeviceSession.validPassword(""));

		HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		String address = "127.0.0.1:" + server.getAddress().getPort();
		String sample = "ab".repeat(16);
		String expected = "Bearer " + sample;
		String success = "{\"accessLevel\":21,\"executable\":true,\"token\":\"" + sample + "\"}";
		AtomicInteger reply = new AtomicInteger(200);
		AtomicInteger forwarded = new AtomicInteger();
		AtomicInteger revoked = new AtomicInteger();
		AtomicInteger routed = new AtomicInteger();
		DeviceSession.Transport network = url -> {
			routed.incrementAndGet();
			return (HttpURLConnection) url.openConnection(java.net.Proxy.NO_PROXY);
		};
		server.createContext("/login", exchange -> {
			String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.US_ASCII);
			boolean valid = "POST".equals(exchange.getRequestMethod())
					&& exchange.getRequestURI().getRawQuery() == null
					&& exchange.getRequestHeaders().getFirst("Authorization") == null
					&& "application/x-www-form-urlencoded".equals(exchange.getRequestHeaders().getFirst("Content-Type"))
					&& body.equals("password=+a%2B%26%3D%25+");
			int code = valid ? reply.get() : 422;
			if (code == 302) exchange.getResponseHeaders().set("Location", "/redirect");
			if (code == 401) exchange.getResponseHeaders().set("WWW-Authenticate", "Basic realm=\"test\"");
			byte[] response = (code == 201 ? "x".repeat(1025) : success).getBytes(StandardCharsets.US_ASCII);
			exchange.sendResponseHeaders(code == 201 ? 200 : code, response.length);
			exchange.getResponseBody().write(response);
			exchange.close();
		});
		server.createContext("/", exchange -> {
			boolean authorized = expected.equals(exchange.getRequestHeaders().getFirst("Authorization"));
			exchange.sendResponseHeaders(authorized ? 204 : 401, -1);
			exchange.close();
		});
		server.createContext("/redirect", exchange -> {
			forwarded.incrementAndGet();
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		});
		server.createContext("/logout", exchange -> {
			if ("POST".equals(exchange.getRequestMethod()) && exchange.getRequestBody().readAllBytes().length == 0
					&& expected.equals(exchange.getRequestHeaders().getFirst("Authorization"))) revoked.incrementAndGet();
			exchange.sendResponseHeaders(204, -1);
			exchange.close();
		});
		server.start();
		try {
			String input = " a+&=% ";
			check(DeviceSession.login(network, address, input).equals(success));
			for (int status : new int[]{302, 400, 401, 403, 429, 503}) {
				reply.set(status);
				try {
					DeviceSession.login(network, address, input);
					throw new AssertionError("Login unexpectedly accepted");
				} catch (DeviceSession.Rejected rejection) {
					check(rejection.status == status);
				}
			}
			reply.set(201);
			try {
				DeviceSession.login(network, address, input);
				throw new AssertionError("Oversized response accepted");
			} catch (IOException expectedFailure) {
				check(!(expectedFailure instanceof DeviceSession.Rejected));
			}
			check(forwarded.get() == 0);
			DeviceSession session = new DeviceSession(network, address, sample, 21, true);
			rejected(() -> new DeviceSession(network, address, sample, 28, true));
			rejected(() -> new DeviceSession(network, address, "z".repeat(32), 21, true));
			check(expected.equals(session.socketAuthorization(URI.create("ws://" + address + "/ws"))));
			for (String url : new String[]{"ws://other.invalid/ws", "ws://" + address + "/ws?x",
					"ws://" + address + "/ws2", "ws://user@" + address + "/ws"}) {
				rejected(() -> session.socketAuthorization(URI.create(url)));
			}
			for (String path : new String[]{"/auth", "/username", "/power", "/receipt", "/report", "/file/download"}) {
				HttpURLConnection connection = session.openAuthorized(URI.create("http://" + address + path).toURL());
				check(!connection.getInstanceFollowRedirects() && !connection.getUseCaches());
				check(connection.getResponseCode() == 204);
				connection.disconnect();
			}
			for (String endpoint : new String[]{"https://www.gstatic.com/", "http://127.0.0.1:1/",
					"http://user@" + address + "/", "http://" + address + "/#fragment"}) {
				HttpURLConnection wrong = (HttpURLConnection) URI.create(endpoint).toURL().openConnection();
				rejected(() -> session.authorize(wrong));
				check(wrong.getRequestProperty("Authorization") == null);
			}
			check(routed.get() == 14);
			session.logout();
			check(revoked.get() == 1 && routed.get() == 15);
			DeviceSession lost = new DeviceSession(url -> {
				throw new IOException("Original network disappeared");
			}, address, sample, 21, true);
			lost.logout();
			check(revoked.get() == 1); // No fallback through the new default route.
			System.out.println("PU850 transport checks passed");
		} finally {
			server.stop(0);
		}
	}
}
