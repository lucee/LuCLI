import { contentTypeForFile } from "./files";
import { snapshotPrefix, type Env } from "./env";

function objectHeaders(obj: R2Object, fileName: string): Headers {
	const headers = new Headers();
	obj.writeHttpMetadata(headers);
	if (!headers.has("content-type")) headers.set("content-type", contentTypeForFile(fileName));
	headers.set("etag", obj.httpEtag);
	headers.set("last-modified", obj.uploaded.toUTCString());
	headers.set("accept-ranges", "bytes");
	headers.set("x-content-type-options", "nosniff");
	return headers;
}

function hasConditional(request: Request): boolean {
	return request.headers.has("if-none-match") || request.headers.has("if-modified-since");
}

/**
 * Streams the object stored under `key` (GET with Range/conditional support, or HEAD).
 * Returns null when the bucket has no such object.
 */
export async function serveFromR2(
	bucket: R2Bucket,
	key: string,
	fileName: string,
	request: Request,
	cacheControl: string
): Promise<Response | null> {
	if (request.method === "HEAD") {
		const head = await bucket.head(key);
		if (!head) return null;
		const headers = objectHeaders(head, fileName);
		headers.set("content-length", String(head.size));
		headers.set("cache-control", cacheControl);
		return new Response(null, { status: 200, headers });
	}

	let obj: R2Object | R2ObjectBody | null;
	try {
		obj = await bucket.get(key, { onlyIf: request.headers, range: request.headers });
	} catch (e) {
		const head = await bucket.head(key);
		if (!head) return null;
		if (!request.headers.has("range")) throw e;
		const headers = objectHeaders(head, fileName);
		headers.set("content-range", `bytes */${head.size}`);
		headers.set("cache-control", "no-store");
		return new Response(null, { status: 416, headers });
	}
	if (!obj) return null;

	const headers = objectHeaders(obj, fileName);
	headers.set("cache-control", cacheControl);
	if (!("body" in obj)) {
		return new Response(null, { status: hasConditional(request) ? 304 : 412, headers });
	}

	const range = obj.range as { offset?: number; length?: number; suffix?: number } | undefined;
	if (range && request.headers.has("range")) {
		let offset: number;
		let length: number;
		if (range.suffix !== undefined) {
			length = Math.min(range.suffix, obj.size);
			offset = obj.size - length;
		} else {
			offset = range.offset ?? 0;
			length = range.length ?? obj.size - offset;
		}
		headers.set("content-range", `bytes ${offset}-${offset + length - 1}/${obj.size}`);
		headers.set("content-length", String(length));
		return new Response(obj.body, { status: 206, headers });
	}
	headers.set("content-length", String(obj.size));
	return new Response(obj.body, { status: 200, headers });
}

export function snapshotKey(env: Env, version: string, fileName: string): string {
	return `${snapshotPrefix(env)}${version}/${fileName}`;
}

export async function listSnapshotVersions(bucket: R2Bucket, prefix: string): Promise<string[]> {
	const versions: string[] = [];
	let cursor: string | undefined;
	do {
		const page: R2Objects = await bucket.list({ prefix, delimiter: "/", cursor });
		for (const dir of page.delimitedPrefixes) {
			const name = dir.slice(prefix.length).replace(/\/$/, "");
			if (name && name !== "latest") versions.push(name);
		}
		cursor = page.truncated ? page.cursor : undefined;
	} while (cursor);
	return versions;
}

export async function listSnapshotFiles(bucket: R2Bucket, prefix: string, version: string): Promise<string[]> {
	const base = `${prefix}${version}/`;
	const files: string[] = [];
	let cursor: string | undefined;
	do {
		const page: R2Objects = await bucket.list({ prefix: base, cursor });
		for (const obj of page.objects) {
			const name = obj.key.slice(base.length);
			if (name && !name.includes("/")) files.push(name);
		}
		cursor = page.truncated ? page.cursor : undefined;
	} while (cursor);
	return files;
}

export async function readLatestSnapshotVersion(bucket: R2Bucket, prefix: string): Promise<string | null> {
	const obj = await bucket.get(`${prefix}latest/version.txt`);
	if (!obj) return null;
	const text = (await obj.text()).trim();
	return text || null;
}
