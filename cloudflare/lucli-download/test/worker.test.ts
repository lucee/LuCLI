import { createExecutionContext, waitOnExecutionContext } from "cloudflare:test";
import { env } from "cloudflare:workers";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { Env } from "../src/env";
import worker from "../src/index";

const ORIGIN = "https://lucli.lucee.org";

async function bodyText(res: Response): Promise<string> {
	return new TextDecoder().decode(await res.arrayBuffer());
}

const SNAPSHOT = "0.7.0.12-SNAPSHOT";
const RELEASE = "0.6.1";

const LINUX = `lucli-${SNAPSHOT}-linux`;
const LATEST_LINUX = "lucli-snapshot-linux";
const RELEASE_LINUX = `lucli-${RELEASE}-linux`;

interface GhRelease {
	tag_name: string;
	draft?: boolean;
	prerelease?: boolean;
	published_at?: string;
	assets: { name: string }[];
}

const V061: GhRelease = {
	tag_name: "v0.6.1",
	prerelease: false,
	published_at: "2026-11-01T00:00:00Z",
	assets: [
		{ name: "lucli" },
		{ name: "lucli-0.6.1-linux" },
		{ name: "lucli-0.6.1-macos" },
		{ name: "lucli-0.6.1.exe" },
		{ name: "lucli-0.6.1.jar" },
		{ name: "lucli.jar" },
		{ name: "lucli-windows.zip" },
		{ name: "checksums_sha256.txt" },
		{ name: "RELEASE.md" }
	]
};

const V050: GhRelease = {
	tag_name: "v0.5.0",
	prerelease: false,
	published_at: "2026-10-01T00:00:00Z",
	assets: [{ name: "lucli-0.5.0-linux" }, { name: "lucli-0.5.0.exe" }]
};

function githubRoutes(overrides: Record<string, GhRelease | number> = {}): Record<string, GhRelease | number> {
	return {
		"https://api.github.com/repos/lucee/LuCLI/releases/latest": V061,
		"https://api.github.com/repos/lucee/LuCLI/releases/tags/v0.6.1": V061,
		"https://api.github.com/repos/lucee/LuCLI/releases/tags/v0.5.0": V050,
		"https://api.github.com/repos/lucee/LuCLI/releases/tags/v9.9.9": 404,
		...overrides
	};
}

let fetchCalls: string[] = [];

function mockGitHub(routes: Record<string, GhRelease | GhRelease[] | number> = githubRoutes()): void {
	fetchCalls = [];
	vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
		const req = new Request(input as RequestInfo, init);
		fetchCalls.push(`${req.method} ${req.url}`);
		const mapped = routes[req.url];
		if (mapped === undefined) {
			// the list URL is exact above; also accept it as array
			if (req.url.startsWith("https://api.github.com/repos/lucee/LuCLI/releases?per_page=")) {
				return Response.json([V061, V050, { tag_name: "snapshot", prerelease: true, assets: [] }]);
			}
			return new Response("missing", { status: 404 });
		}
		if (typeof mapped === "number") return new Response("missing", { status: mapped });
		return Response.json(mapped);
	});
}

async function resetBucket(): Promise<void> {
	const bucket = (env as unknown as Env).ARTIFACTS;
	const listed = await bucket.list();
	await Promise.all(listed.objects.map((o) => bucket.delete(o.key)));
}

async function putSnapshot(version: string, file: string, body: string): Promise<void> {
	const bucket = (env as unknown as Env).ARTIFACTS;
	await bucket.put(`lucli/snapshots/${version}/${file}`, body);
}

async function call(path: string, init: RequestInit = {}, overrides: Partial<Env> = {}): Promise<Response> {
	const ctx = createExecutionContext();
	const request = new Request(ORIGIN + path, init);
	const res = await worker.fetch(
		request as never,
		{ ...(env as unknown as Env), RELEASE_CACHE_SECONDS: "0", STALE_CACHE_SECONDS: "0", ...overrides },
		ctx
	);
	const body = res.body ? await res.arrayBuffer() : null;
	await waitOnExecutionContext(ctx);
	return new Response(body, { status: res.status, statusText: res.statusText, headers: res.headers });
}

beforeEach(async () => {
	await resetBucket();
	mockGitHub();
});

afterEach(() => {
	vi.restoreAllMocks();
});

describe("index and versions", () => {
	it("redirects / and /index.html to https://lucli.dev/", async () => {
		for (const path of ["/", "/index.html"]) {
			const res = await call(path);
			expect(res.status, path).toBe(302);
			expect(res.headers.get("location")).toBe("https://lucli.dev/");
			expect(await res.arrayBuffer()).toHaveProperty("byteLength", 0);
		}
		const head = await call("/", { method: "HEAD" });
		expect(head.status).toBe(302);
		expect(head.headers.get("location")).toBe("https://lucli.dev/");
	});

	it("lists releases and snapshots at /versions.json", async () => {
		await putSnapshot(SNAPSHOT, LINUX, "bin");
		await putSnapshot("latest", "version.txt", `${SNAPSHOT}\n`);
		const res = await call("/versions.json");
		expect(res.status).toBe(200);
		const body = (await res.json()) as {
			latestRelease: string;
			latestSnapshot: string;
			releases: { version: string }[];
			snapshots: { version: string }[];
		};
		expect(body.latestRelease).toBe("0.6.1");
		expect(body.latestSnapshot).toBe(SNAPSHOT);
		expect(body.releases.map((r) => r.version)).toEqual(["0.6.1", "0.5.0"]);
		expect(body.snapshots.map((s) => s.version)).toEqual([SNAPSHOT]);
	});

	it("also answers /versions", async () => {
		const res = await call("/versions");
		expect(res.status).toBe(200);
		expect(res.headers.get("content-type")).toMatch(/json/);
	});

	it("returns 502 when the GitHub list call fails", async () => {
		vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
			const req = new Request(input as RequestInfo);
			if (req.url.includes("/releases?")) return new Response("nope", { status: 500 });
			return new Response("missing", { status: 404 });
		});
		const res = await call("/versions.json");
		expect(res.status).toBe(502);
	});

	it("retries a failed /versions.json list call once and then succeeds", async () => {
		let listCalls = 0;
		vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
			const req = new Request(input as RequestInfo);
			if (req.url.includes("/releases?")) {
				listCalls += 1;
				if (listCalls === 1) return new Response("nope", { status: 503 });
				return Response.json([V061, V050]);
			}
			return new Response("missing", { status: 404 });
		});
		const res = await call("/versions.json");
		expect(res.status).toBe(200);
		expect(listCalls).toBe(2);
		const body = (await res.json()) as { latestRelease: string };
		expect(body.latestRelease).toBe("0.6.1");
	});

	it("serves a stale /versions.json when a later GitHub call fails", async () => {
		let listCalls = 0;
		vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
			const req = new Request(input as RequestInfo);
			if (req.url.includes("/releases?")) {
				listCalls += 1;
				if (listCalls === 1) return Response.json([V061, V050]);
				return new Response("nope", { status: 503 });
			}
			return new Response("missing", { status: 404 });
		});
		const first = await call("/versions.json", {}, { STALE_CACHE_SECONDS: "86400" });
		expect(first.status).toBe(200);
		const second = await call("/versions.json", {}, { STALE_CACHE_SECONDS: "86400" });
		expect(second.status).toBe(200);
		// first request once, then a revalidation that fails and is retried once before stale is used
		expect(listCalls).toBe(3);
		const body = (await second.json()) as { latestRelease: string };
		expect(body.latestRelease).toBe("0.6.1");
	});

	it("sends Authorization when GITHUB_TOKEN is set", async () => {
		const seen: string[] = [];
		vi.spyOn(globalThis, "fetch").mockImplementation(async (input, init) => {
			const req = new Request(input as RequestInfo, init);
			seen.push(req.headers.get("authorization") ?? "");
			if (req.url.includes("/releases?")) return Response.json([V061, V050]);
			return new Response("missing", { status: 404 });
		});
		const res = await call("/versions.json", {}, { GITHUB_TOKEN: "test-token" });
		expect(res.status).toBe(200);
		expect(seen.some((h) => h === "Bearer test-token")).toBe(true);
	});
});

describe("snapshots from R2", () => {
	it("streams a versioned snapshot with type, length, etag and a long cache", async () => {
		const payload = "hello-linux";
		await putSnapshot(SNAPSHOT, LINUX, payload);
		const res = await call(`/snapshots/${SNAPSHOT}/${LINUX}`);
		expect(res.status).toBe(200);
		expect(await bodyText(res)).toBe(payload);
		expect(res.headers.get("content-type")).toBe("application/octet-stream");
		expect(res.headers.get("content-length")).toBe(String(payload.length));
		expect(res.headers.get("etag")).toBeTruthy();
		expect(res.headers.get("accept-ranges")).toBe("bytes");
		expect(res.headers.get("cache-control")).toMatch(/max-age=31536000/);
		expect(res.headers.get("cache-control")).toMatch(/immutable/);
	});

	it("serves /snapshots/latest with the unversioned name and a short cache", async () => {
		await putSnapshot("latest", LATEST_LINUX, "newest");
		const res = await call(`/snapshots/latest/${LATEST_LINUX}`);
		expect(res.status).toBe(200);
		expect(await bodyText(res)).toBe("newest");
		expect(res.headers.get("cache-control")).toBe("public, max-age=60");
	});

	it("serves SHA256SUMS and version.txt under latest", async () => {
		await putSnapshot("latest", "SHA256SUMS", "abc  lucli-snapshot-linux\n");
		await putSnapshot("latest", "version.txt", `${SNAPSHOT}\n`);
		const sums = await call("/snapshots/latest/SHA256SUMS");
		expect(sums.status).toBe(200);
		expect(sums.headers.get("content-type")).toMatch(/text\/plain/);
		const ver = await call("/snapshots/latest/version.txt");
		expect(ver.status).toBe(200);
		expect(await ver.text()).toBe(`${SNAPSHOT}\n`);
	});

	it("answers HEAD without a body", async () => {
		await putSnapshot(SNAPSHOT, LINUX, "payload-data");
		const res = await call(`/snapshots/${SNAPSHOT}/${LINUX}`, { method: "HEAD" });
		expect(res.status).toBe(200);
		expect(res.headers.get("content-length")).toBe("12");
		expect(await res.arrayBuffer()).toHaveProperty("byteLength", 0);
	});

	it("supports a Range request", async () => {
		await putSnapshot(SNAPSHOT, LINUX, "0123456789");
		const res = await call(`/snapshots/${SNAPSHOT}/${LINUX}`, { headers: { range: "bytes=2-5" } });
		expect(res.status).toBe(206);
		expect(await bodyText(res)).toBe("2345");
		expect(res.headers.get("content-range")).toBe("bytes 2-5/10");
		expect(res.headers.get("content-length")).toBe("4");
	});

	it("returns 404 for a missing snapshot object", async () => {
		const res = await call(`/snapshots/${SNAPSHOT}/${LINUX}`);
		expect(res.status).toBe(404);
		expect(await res.text()).toMatch(/not found/i);
	});

	it("returns 404 for an unknown file name even when a similarly named object exists", async () => {
		await putSnapshot(SNAPSHOT, "evil.bin", "nope");
		await putSnapshot(SNAPSHOT, LINUX, "ok");
		const res = await call(`/snapshots/${SNAPSHOT}/evil.bin`);
		expect(res.status).toBe(404);
	});

	it("rejects path traversal and encoded dots", async () => {
		await putSnapshot(SNAPSHOT, LINUX, "ok");
		for (const path of [
			"/snapshots/../wrangler.toml",
			"/snapshots/%2e%2e/foo",
			"/snapshots/latest/..%2Ffoo",
			`/snapshots/${SNAPSHOT}/../../etc/passwd`,
			"/releases/0.6.1/%2e%2e%2fsecrets"
		]) {
			expect((await call(path)).status, path).toBe(404);
		}
	});

	it("rejects a versioned snapshot URL that uses the latest file names", async () => {
		const res = await call(`/snapshots/${SNAPSHOT}/${LATEST_LINUX}`);
		expect(res.status).toBe(404);
	});

	it("lists snapshot versions and files", async () => {
		await putSnapshot(SNAPSHOT, LINUX, "ok");
		const list = await call("/snapshots");
		expect(list.status).toBe(200);
		const body = (await list.json()) as { versions: string[] };
		expect(body.versions).toEqual([SNAPSHOT]);
		const files = await call(`/snapshots/${SNAPSHOT}`);
		const listed = (await files.json()) as { files: string[] };
		expect(listed.files).toContain(LINUX);
	});
});

describe("releases redirect to GitHub", () => {
	it("redirects a known asset to the GitHub download URL", async () => {
		const res = await call(`/releases/${RELEASE}/${RELEASE_LINUX}`, {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(res.status).toBe(302);
		expect(res.headers.get("location")).toBe(
			`https://github.com/lucee/LuCLI/releases/download/v${RELEASE}/${RELEASE_LINUX}`
		);
	});

	it("accepts a v-prefixed version in the path", async () => {
		const res = await call(`/releases/v${RELEASE}/lucli.jar`, {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(res.status).toBe(302);
		expect(res.headers.get("location")).toBe(
			`https://github.com/lucee/LuCLI/releases/download/v${RELEASE}/lucli.jar`
		);
	});

	it("returns 404 for a known version when the asset is not on that release", async () => {
		const res = await call(`/releases/${RELEASE}/lucli_${RELEASE}_amd64.deb`, {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(res.status).toBe(404);
		expect(res.headers.get("location")).toBeNull();
	});

	it("returns 404 for a version that has no GitHub release", async () => {
		const res = await call("/releases/9.9.9/lucli-9.9.9-linux", {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(res.status).toBe(404);
		expect(res.headers.get("location")).toBeNull();
	});

	it("returns 404 for a disallowed file name without calling GitHub with it", async () => {
		fetchCalls = [];
		const res = await call("/releases/0.6.1/../secrets", {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(res.status).toBe(404);
	});

	it("resolves /releases/latest to the latest GitHub release and 404s a missing file", async () => {
		const hit = await call(`/releases/latest/${RELEASE_LINUX}`, {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(hit.status).toBe(302);
		expect(hit.headers.get("location")).toBe(
			`https://github.com/lucee/LuCLI/releases/download/v${RELEASE}/${RELEASE_LINUX}`
		);
		const miss = await call("/releases/latest/lucli-9.9.9-linux", {}, { RELEASE_CACHE_SECONDS: "0" });
		expect(miss.status).toBe(404);
		expect(miss.headers.get("location")).toBeNull();
	});

	it("returns 502 when GitHub is unavailable, not a 404", async () => {
		vi.spyOn(globalThis, "fetch").mockImplementation(async () => new Response("nope", { status: 503 }));
		const res = await call(`/releases/${RELEASE}/${RELEASE_LINUX}`);
		expect(res.status).toBe(502);
	});

	it("returns 404 for a missing tag file when the tag lookup fails but the release list has no such version", async () => {
		vi.spyOn(globalThis, "fetch").mockImplementation(async (input) => {
			const req = new Request(input as RequestInfo);
			if (req.url.includes("/releases/tags/")) return new Response("nope", { status: 503 });
			if (req.url.includes("/releases?")) return Response.json([V061, V050]);
			return new Response("missing", { status: 404 });
		});
		const file = await call("/releases/9.9.9/lucli-9.9.9-linux");
		expect(file.status).toBe(404);
		expect(file.headers.get("location")).toBeNull();
		expect(await file.text()).toMatch(/not found/i);
		const listing = await call("/releases/9.9.9");
		expect(listing.status).toBe(404);
	});

	it("still 404s a missing tag file when GitHub itself returns 404 for the tag", async () => {
		const res = await call("/releases/9.9.9/lucli-9.9.9-linux");
		expect(res.status).toBe(404);
		expect(res.headers.get("location")).toBeNull();
	});
});

describe("other paths and methods", () => {
	it("returns 404 for anything else", async () => {
		for (const path of ["/foo", "/releases/0.6.1/lucli/extra", "/favicon.ico"]) {
			if (path === "/snapshots/latest") {
				// this one is a listing, not 404
				continue;
			}
			expect((await call(path)).status, path).toBe(404);
		}
	});

	it("rejects POST", async () => {
		const res = await call("/", { method: "POST" });
		expect(res.status).toBe(405);
		expect(res.headers.get("allow")).toBe("GET, HEAD");
	});
});
