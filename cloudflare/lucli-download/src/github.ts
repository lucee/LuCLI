import { githubRepo, releaseCacheSeconds, type Env } from "./env";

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

async function cachedJson<T>(
	cacheKey: string,
	ttlSeconds: number,
	loader: () => Promise<{ status: number; body: T | null }>
): Promise<{ status: number; body: T | null }> {
	if (ttlSeconds > 0) {
		const cached = await caches.default.match(cacheKey);
		if (cached) {
			if (cached.status === 404) return { status: 404, body: null };
			return { status: cached.status, body: (await cached.json()) as T };
		}
	}
	const result = await loader();
	if (ttlSeconds > 0 && (result.status === 200 || result.status === 404)) {
		const body = result.status === 200 ? JSON.stringify(result.body) : "";
		const response = new Response(body, {
			status: result.status,
			headers: {
				"content-type": "application/json",
				"cache-control": `public, max-age=${ttlSeconds}`
			}
		});
		await caches.default.put(cacheKey, response);
	}
	return result;
}

async function githubGet(url: string): Promise<Response> {
	return fetch(url, {
		headers: {
			"user-agent": UA,
			accept: "application/vnd.github+json",
			"x-github-api-version": "2022-11-28"
		}
	});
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

export async function getReleaseByTag(env: Env, tag: string): Promise<"missing" | "error" | Release> {
	const ttl = releaseCacheSeconds(env);
	const url = `${apiBase(env)}/releases/tags/${encodeURIComponent(tag)}`;
	const result = await cachedJson<Release>(`${CACHE_ORIGIN}/tags/${tag}`, ttl, async () => {
		const res = await githubGet(url);
		if (res.status === 404) return { status: 404, body: null };
		if (!res.ok) {
			console.error(`GitHub ${res.status} for ${url}`);
			return { status: res.status, body: null };
		}
		const release = toRelease((await res.json()) as GitHubRelease);
		if (!release) return { status: 404, body: null };
		return { status: 200, body: release };
	});
	if (result.status === 404) return "missing";
	if (result.status !== 200 || !result.body) return "error";
	return result.body;
}

export async function getLatestRelease(env: Env): Promise<"missing" | "error" | Release> {
	const ttl = releaseCacheSeconds(env);
	const url = `${apiBase(env)}/releases/latest`;
	const result = await cachedJson<Release>(`${CACHE_ORIGIN}/latest`, ttl, async () => {
		const res = await githubGet(url);
		if (res.status === 404) return { status: 404, body: null };
		if (!res.ok) {
			console.error(`GitHub ${res.status} for ${url}`);
			return { status: res.status, body: null };
		}
		const release = toRelease((await res.json()) as GitHubRelease);
		if (!release) return { status: 404, body: null };
		return { status: 200, body: release };
	});
	if (result.status === 404) return "missing";
	if (result.status !== 200 || !result.body) return "error";
	return result.body;
}

export async function listReleases(env: Env): Promise<"error" | Release[]> {
	const ttl = releaseCacheSeconds(env);
	const url = `${apiBase(env)}/releases?per_page=100`;
	const result = await cachedJson<Release[]>(`${CACHE_ORIGIN}/list`, ttl, async () => {
		const res = await githubGet(url);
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
