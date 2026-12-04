import type { Env } from "./env";
import {
	latestSnapshotCacheSeconds,
	snapshotPrefix,
	versionedSnapshotCacheSeconds
} from "./env";
import { isAllowedFile, normalizeVersion, parsePath, type Kind } from "./files";
import {
	getLatestRelease,
	getReleaseByTag,
	listReleases,
	releaseDownloadUrl,
	tagForVersion,
	type Release
} from "./github";
import {
	listSnapshotFiles,
	listSnapshotVersions,
	readLatestSnapshotVersion,
	serveFromR2,
	snapshotKey
} from "./r2";

const INDEX = `lucli.lucee.org — LuCLI downloads

Snapshots (from Cloudflare R2; retained for 30 days):
  /snapshots/<version>/<file>
  /snapshots/latest/<file>

Releases (302 to the matching GitHub Release asset, 404 if it does not exist):
  /releases/<version>/<file>
  /releases/latest/<file>

Version list:
  /versions.json

A missing version or file returns 404.
`;

const COMMON = {
	"x-content-type-options": "nosniff"
} as const;

function text(body: string, status = 200, extra: HeadersInit = {}): Response {
	return new Response(body, {
		status,
		headers: {
			...COMMON,
			"content-type": "text/plain; charset=utf-8",
			"cache-control": status === 200 ? "public, max-age=300" : "no-store",
			...extra
		}
	});
}

function json(data: unknown, status = 200, extra: HeadersInit = {}): Response {
	return new Response(JSON.stringify(data, null, 2) + "\n", {
		status,
		headers: {
			...COMMON,
			"content-type": "application/json; charset=utf-8",
			"access-control-allow-origin": "*",
			"cache-control": status === 200 ? "public, max-age=60" : "no-store",
			...extra
		}
	});
}

function notFound(message = "Not Found\n"): Response {
	return text(message, 404);
}

function methodNotAllowed(): Response {
	return text("Method Not Allowed\n", 405, { allow: "GET, HEAD" });
}

function badGateway(message = "Upstream unavailable\n"): Response {
	return text(message, 502);
}

function cacheControlForSnapshot(env: Env, version: string): string {
	const seconds =
		version === "latest" ? latestSnapshotCacheSeconds(env) : versionedSnapshotCacheSeconds(env);
	if (seconds <= 0) return "no-store";
	if (version === "latest") return `public, max-age=${seconds}`;
	return `public, max-age=${seconds}, immutable`;
}

function compareVersions(a: string, b: string): number {
	const as = a.split(/[.-]/);
	const bs = b.split(/[.-]/);
	const len = Math.max(as.length, bs.length);
	for (let i = 0; i < len; i++) {
		const av = as[i] ?? "";
		const bv = bs[i] ?? "";
		const an = Number(av);
		const bn = Number(bv);
		if (Number.isFinite(an) && Number.isFinite(bn) && an !== bn) return bn - an;
		if (av !== bv) return av < bv ? 1 : -1;
	}
	return 0;
}

export async function handleRequest(request: Request, env: Env, _ctx: ExecutionContext): Promise<Response> {
	if (request.method !== "GET" && request.method !== "HEAD") {
		return methodNotAllowed();
	}

	const url = new URL(request.url);
	const parts = parsePath(url.pathname);
	if (parts === null) return notFound();

	if (parts.length === 0) {
		return maybeHead(request, text(INDEX));
	}

	if (parts.length === 1 && (parts[0] === "versions" || parts[0] === "versions.json")) {
		return maybeHead(request, await versionsResponse(env));
	}

	if (parts[0] === "snapshots") {
		return maybeHead(request, await handleSnapshots(request, env, parts.slice(1)));
	}

	if (parts[0] === "releases") {
		return maybeHead(request, await handleReleases(env, parts.slice(1)));
	}

	return notFound();
}

function maybeHead(request: Request, response: Response): Response {
	if (request.method !== "HEAD") return response;
	return new Response(null, { status: response.status, headers: response.headers });
}

async function handleSnapshots(request: Request, env: Env, rest: string[]): Promise<Response> {
	if (rest.length === 0) {
		const versions = await listSnapshotVersions(env.ARTIFACTS, snapshotPrefix(env));
		versions.sort(compareVersions);
		const latest = await readLatestSnapshotVersion(env.ARTIFACTS, snapshotPrefix(env));
		return json({ latest: latest, versions });
	}

	if (rest.length > 2) return notFound();

	const version = rest[0] === "latest" ? "latest" : normalizeVersion(rest[0]);
	if (!version) return notFound();

	if (rest.length === 1) {
		const files = await listSnapshotFiles(env.ARTIFACTS, snapshotPrefix(env), version);
		if (version !== "latest" && files.length === 0) {
			const head = await env.ARTIFACTS.list({ prefix: snapshotKey(env, version, ""), limit: 1 });
			if (head.objects.length === 0) return notFound();
		}
		return json({ version, files });
	}

	const fileName = rest[1];
	const kind: Kind = version === "latest" ? "snapshot-latest" : "snapshot-versioned";
	if (!isAllowedFile(kind, version, fileName)) return notFound();

	const key = snapshotKey(env, version, fileName);
	const served = await serveFromR2(
		env.ARTIFACTS,
		key,
		fileName,
		request,
		cacheControlForSnapshot(env, version)
	);
	return served ?? notFound();
}

async function handleReleases(env: Env, rest: string[]): Promise<Response> {
	if (rest.length === 0) {
		const listed = await listReleases(env);
		if (listed === "error") return badGateway();
		return json({
			latest: listed.find((r) => !r.prerelease)?.version ?? listed[0]?.version ?? null,
			versions: listed.map((r) => r.version)
		});
	}

	if (rest.length > 2) return notFound();

	let release: Release | "missing" | "error";
	let versionLabel: string;
	if (rest[0] === "latest") {
		release = await getLatestRelease(env);
		versionLabel = "latest";
	} else {
		const version = normalizeVersion(rest[0]);
		if (!version) return notFound();
		versionLabel = version;
		release = await getReleaseByTag(env, tagForVersion(version));
	}

	if (release === "error") return badGateway();
	if (release === "missing") return notFound();

	if (rest.length === 1) {
		return json({ version: release.version, tag: release.tag, files: release.assets });
	}

	const fileName = rest[1];
	if (!isAllowedFile("release", release.version, fileName)) return notFound();
	if (!release.assets.includes(fileName)) return notFound();

	const location = releaseDownloadUrl(env, release.tag, fileName);
	const immutable = rest[0] !== "latest";
	return new Response(null, {
		status: 302,
		headers: {
			...COMMON,
			location,
			"cache-control": immutable ? "public, max-age=300" : "public, max-age=60"
		}
	});
}

async function versionsResponse(env: Env): Promise<Response> {
	const [snapshots, latestSnapshot, listed] = await Promise.all([
		listSnapshotVersions(env.ARTIFACTS, snapshotPrefix(env)),
		readLatestSnapshotVersion(env.ARTIFACTS, snapshotPrefix(env)),
		listReleases(env)
	]);
	if (listed === "error") return badGateway();
	snapshots.sort(compareVersions);
	const latestRelease = listed.find((r) => !r.prerelease) ?? listed[0] ?? null;
	return json({
		latestRelease: latestRelease?.version ?? null,
		latestSnapshot: latestSnapshot,
		releases: listed.map((r) => ({
			version: r.version,
			tag: r.tag,
			prerelease: r.prerelease,
			assets: r.assets
		})),
		snapshots: snapshots.map((version) => ({ version }))
	});
}
