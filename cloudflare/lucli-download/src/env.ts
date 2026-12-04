export interface Env {
	ARTIFACTS: R2Bucket;
	R2_PREFIX?: string;
	GITHUB_REPO?: string;
	/** Optional; raises the GitHub API rate limit. Set with `wrangler secret put GITHUB_TOKEN`. */
	GITHUB_TOKEN?: string;
	RELEASE_CACHE_SECONDS?: string;
	/** How long a previously successful GitHub lookup may be served if GitHub later fails. */
	STALE_CACHE_SECONDS?: string;
	LATEST_SNAPSHOT_CACHE_SECONDS?: string;
	VERSIONED_SNAPSHOT_CACHE_SECONDS?: string;
}

const DEFAULT_PREFIX = "lucli/snapshots/";
const DEFAULT_REPO = "lucee/LuCLI";

export function snapshotPrefix(env: Env): string {
	let prefix = (env.R2_PREFIX ?? DEFAULT_PREFIX).trim();
	prefix = prefix.replace(/^\/+/, "");
	if (!prefix.endsWith("/")) prefix += "/";
	return prefix;
}

export function githubRepo(env: Env): string {
	const repo = (env.GITHUB_REPO ?? DEFAULT_REPO).trim();
	return repo || DEFAULT_REPO;
}

export function intVar(value: string | undefined, fallback: number): number {
	if (value == null || value.trim() === "") return fallback;
	const n = Number(value);
	return Number.isFinite(n) && n >= 0 ? Math.floor(n) : fallback;
}

export function releaseCacheSeconds(env: Env): number {
	return intVar(env.RELEASE_CACHE_SECONDS, 300);
}

export function staleCacheSeconds(env: Env): number {
	return intVar(env.STALE_CACHE_SECONDS, 86_400);
}

export function latestSnapshotCacheSeconds(env: Env): number {
	return intVar(env.LATEST_SNAPSHOT_CACHE_SECONDS, 60);
}

export function versionedSnapshotCacheSeconds(env: Env): number {
	return intVar(env.VERSIONED_SNAPSHOT_CACHE_SECONDS, 31_536_000);
}
