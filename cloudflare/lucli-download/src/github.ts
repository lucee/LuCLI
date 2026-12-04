import { githubRepo, releaseCacheSeconds, staleCacheSeconds, type Env } from "./env";

export interface Release {
	tag: string;
	version: string;
	prerelease: boolean;
	assets: string[];
	publishedAt: string | null;
}

const UA = "lucli-download (+https://github.com/lucee/LuCLI)";
const CACHE_ORIGIN = "https://lucli-download.cache/github";

function apiBase(env: Env): string {
	return `https://api.github.com/repos/${githubRepo(env)}`;
}

function downloadBase(env: Env, tag: string): string {
	return `https://github.com/${githubRepo(env)}/releases/download/${tag}`;
}

export function releaseDownloadUrl(env: Env, tag: string, fileName: string): string {
	return `${downloadBase(env, tag)}/${fileName}`;
}

interface CacheEntry<T> {
	status: number;
	body: T | null;
	fetchedAt: number;
}

function cacheRequest(cacheKey: string): Request {
	return new Request(cacheKey, { method: "GET" });
}

async function readCache<T>(cacheKey: string): Promise<CacheEntry<T> | null> {
	const cached = await caches.default.match(cacheRequest(cacheKey));
	if (!cached) return null;
	try {
		const entry = (await cached.json()) as CacheEntry<T>;
		if (typeof entry?.status !== "number" || typeof entry.fetchedAt !== "number") return null;
		return entry;
	} catch {
		return null;
	}
}

async function writeCache<T>(cacheKey: string, entry: CacheEntry<T>, storeSeconds: number): Promise<void> {
	if (storeSeconds <= 0) return;
	const response = new Response(JSON.stringify(entry), {
		// Always 200: the Cache API may refuse to store a 404 Response.
		status: 200,
		headers: {
			"content-type": "application/json",
			"cache-control": `public, max-age=${storeSeconds}`
		}
	});
	try {
		await caches.default.put(cacheRequest(cacheKey), response);
	} catch (err) {
		console.error("cache put failed", err);
	}
}

function ageSeconds(entry: CacheEntry<unknown>, now: number): number {
	return (now - entry.fetchedAt) / 1000;
}

/**
 * Fresh cache is returned as-is. On a loader error, a still-valid stale entry is
 * served instead of failing the request. 404 lookups are cached the same way.
 */
async function cachedJson<T>(
	env: Env,
	cacheKey: string,
	loader: () => Promise<{ status: number; body: T | null }>
): Promise<{ status: number; body: T | null }> {
	const freshTtl = releaseCacheSeconds(env);
	const staleTtl = staleCacheSeconds(env);
	const now = Date.now();
	const cached = staleTtl > 0 || freshTtl > 0 ? await readCache<T>(cacheKey) : null;
	if (cached && freshTtl > 0 && ageSeconds(cached, now) < freshTtl) {
		return { status: cached.status, body: cached.body };
	}

	const result = await loader();
	if (result.status === 200 || result.status === 404) {
		await writeCache(cacheKey, { ...result, fetchedAt: now }, Math.max(freshTtl, staleTtl));
		return result;
	}
	if (cached && staleTtl > 0 && ageSeconds(cached, now) < staleTtl) {
		return { status: cached.status, body: cached.body };
	}
	return result;
}

function isRetryableStatus(status: number): boolean {
	return status === 403 || status === 408 || status === 425 || status === 429 || status >= 500;
}

function githubHeaders(env: Env): Headers {
	const headers = new Headers({
		"user-agent": UA,
		accept: "application/vnd.github+json",
		"x-github-api-version": "2022-11-28"
	});
	const token = env.GITHUB_TOKEN?.trim();
	if (token) headers.set("authorization", `Bearer ${token}`);
	return headers;
}

/** GET the GitHub API, retrying once on a transient failure or a network error. */
async function githubGet(env: Env, url: string): Promise<Response | "network-error"> {
	let last: Response | "network-error" = "network-error";
	for (let attempt = 0; attempt < 2; attempt++) {
		try {
			const res = await fetch(url, { headers: githubHeaders(env) });
			if (res.ok || res.status === 404 || !isRetryableStatus(res.status) || attempt === 1) {
				return res;
			}
			last = res;
		} catch (err) {
			console.error(`GitHub fetch failed for ${url}`, err);
			last = "network-error";
			if (attempt === 1) return last;
		}
	}
	return last;
}

interface GitHubAsset {
	name: string;
}

interface GitHubRelease {
	tag_name: string;
	draft?: boolean;
	prerelease?: boolean;
	published_at?: string | null;
	assets?: GitHubAsset[];
}

function toRelease(raw: GitHubRelease): Release | null {
	if (!raw?.tag_name || raw.draft) return null;
	const tag = raw.tag_name;
	const version = tag.startsWith("v") ? tag.slice(1) : tag;
	return {
		tag,
		version,
		prerelease: Boolean(raw.prerelease),
		assets: (raw.assets ?? []).map((a) => a.name),
		publishedAt: raw.published_at ?? null
	};
}

/** The rolling "snapshot" GitHub prerelease is not a versioned release. */
export function isRollingSnapshotTag(tag: string): boolean {
	return tag === "snapshot" || tag === "vsnapshot";
}

function asLookup(result: { status: number; body: Release | null }): "missing" | "error" | Release {
	if (result.status === 404) return "missing";
	if (result.status !== 200 || !result.body) return "error";
	return result.body;
}

export async function getReleaseByTag(env: Env, tag: string): Promise<"missing" | "error" | Release> {
	const url = `${apiBase(env)}/releases/tags/${encodeURIComponent(tag)}`;
	const result = await cachedJson<Release>(env, `${CACHE_ORIGIN}/tags/${tag}`, async () => {
		const res = await githubGet(env, url);
		if (res === "network-error") return { status: 502, body: null };
		if (res.status === 404) return { status: 404, body: null };
		if (!res.ok) {
			console.error(`GitHub ${res.status} for ${url}`);
			return { status: res.status, body: null };
		}
		const release = toRelease((await res.json()) as GitHubRelease);
		if (!release) return { status: 404, body: null };
		return { status: 200, body: release };
	});
	return asLookup(result);
}

export async function getLatestRelease(env: Env): Promise<"missing" | "error" | Release> {
	const url = `${apiBase(env)}/releases/latest`;
	const result = await cachedJson<Release>(env, `${CACHE_ORIGIN}/latest`, async () => {
		const res = await githubGet(env, url);
		if (res === "network-error") return { status: 502, body: null };
		if (res.status === 404) return { status: 404, body: null };
		if (!res.ok) {
			console.error(`GitHub ${res.status} for ${url}`);
			return { status: res.status, body: null };
		}
		const release = toRelease((await res.json()) as GitHubRelease);
		if (!release) return { status: 404, body: null };
		return { status: 200, body: release };
	});
	return asLookup(result);
}

export async function listReleases(env: Env): Promise<"error" | Release[]> {
	const url = `${apiBase(env)}/releases?per_page=100`;
	const result = await cachedJson<Release[]>(env, `${CACHE_ORIGIN}/list`, async () => {
		const res = await githubGet(env, url);
		if (res === "network-error") return { status: 502, body: null };
		if (!res.ok) {
			console.error(`GitHub ${res.status} for ${url}`);
			return { status: res.status, body: null };
		}
		const raw = (await res.json()) as GitHubRelease[];
		const releases = raw
			.map(toRelease)
			.filter((r): r is Release => r !== null && !isRollingSnapshotTag(r.tag));
		return { status: 200, body: releases };
	});
	if (result.status !== 200 || !result.body) return "error";
	return result.body;
}

export function tagForVersion(version: string): string {
	return version.startsWith("v") ? version : `v${version}`;
}

/**
 * Resolve a release version, including "latest". When the per-tag (or latest)
 * lookup fails, fall back to the release list so a version that is not a known
 * release becomes 404 rather than 502.
 */
export async function lookupRelease(env: Env, version: string | "latest"): Promise<"missing" | "error" | Release> {
	if (version === "latest") {
		const latest = await getLatestRelease(env);
		if (latest !== "error") return latest;
		const listed = await listReleases(env);
		if (listed === "error") return "error";
		return listed.find((r) => !r.prerelease) ?? listed[0] ?? "missing";
	}
	const tag = tagForVersion(version);
	const byTag = await getReleaseByTag(env, tag);
	if (byTag !== "error") return byTag;
	const listed = await listReleases(env);
	if (listed === "error") return "error";
	return listed.find((r) => r.version === version || r.tag === tag) ?? "missing";
}
