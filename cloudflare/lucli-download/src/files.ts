/**
 * Strict validation of version strings and download file names so a request
 * can never traverse out of the snapshot prefix or follow an unexpected GitHub path.
 */

const VERSION_RE = /^\d+\.\d+\.\d+(?:\.\d+)?(?:-[A-Za-z0-9.]+)?$/;
const SAFE_NAME_RE = /^[A-Za-z0-9][A-Za-z0-9._-]*$/;
const MAX_VERSION_LEN = 64;
const MAX_FILE_LEN = 128;

export type Kind = "snapshot-versioned" | "snapshot-latest" | "release";

export function normalizeVersion(raw: string): string | null {
	if (raw === "latest") return "latest";
	let version = raw;
	if (version.startsWith("v") && VERSION_RE.test(version.slice(1))) {
		version = version.slice(1);
	}
	if (version.length === 0 || version.length > MAX_VERSION_LEN) return null;
	if (!VERSION_RE.test(version)) return null;
	return version;
}

export function isSafeFileName(name: string): boolean {
	return name.length > 0 && name.length <= MAX_FILE_LEN && SAFE_NAME_RE.test(name) && !name.includes("..");
}

const SNAPSHOT_LATEST_FILES = new Set([
	"lucli-snapshot-linux",
	"lucli-snapshot-macos",
	"lucli-snapshot.exe",
	"lucli-snapshot.jar",
	"SHA256SUMS",
	"version.txt"
]);

const RELEASE_UNVERSIONED = new Set([
	"lucli",
	"lucli.exe",
	"lucli.jar",
	"lucli.bat",
	"lucli-windows.zip",
	"lucli-windows.zip.sha256",
	"checksums_sha256.txt",
	"SHA256SUMS",
	"RELEASE.md"
]);

function versionedSnapshotFiles(version: string): Set<string> {
	return new Set([
		`lucli-${version}-linux`,
		`lucli-${version}-macos`,
		`lucli-${version}.exe`,
		`lucli-${version}.jar`,
		"SHA256SUMS"
	]);
}

function versionedReleaseFiles(version: string): Set<string> {
	return new Set([
		`lucli-${version}-linux`,
		`lucli-${version}-macos`,
		`lucli-${version}.exe`,
		`lucli-${version}.jar`,
		`lucli-${version}.bat`,
		`lucli_${version}_amd64.deb`
	]);
}

/**
 * True when `name` is an allowed artifact for this kind of URL.
 * Snapshot "latest" keys in R2 use the unversioned lucli-snapshot-* names
 * (see snapshot.yml). Release names follow jreleaser.yml / historical tags.
 */
export function isAllowedFile(kind: Kind, version: string, name: string): boolean {
	if (!isSafeFileName(name)) return false;
	if (kind === "snapshot-latest") return SNAPSHOT_LATEST_FILES.has(name);
	if (kind === "snapshot-versioned") return versionedSnapshotFiles(version).has(name);
	return RELEASE_UNVERSIONED.has(name) || versionedReleaseFiles(version).has(name);
}

export function contentTypeForFile(name: string): string {
	const lower = name.toLowerCase();
	if (lower.endsWith(".jar")) return "application/java-archive";
	if (lower.endsWith(".zip")) return "application/zip";
	if (lower.endsWith(".deb")) return "application/vnd.debian.binary-package";
	if (lower.endsWith(".md")) return "text/markdown; charset=utf-8";
	if (lower.endsWith(".txt") || lower === "sha256sums" || lower.endsWith(".sha256") || lower === "version.txt") {
		return "text/plain; charset=utf-8";
	}
	return "application/octet-stream";
}

/**
 * Split and decode a URL pathname. Returns null when the path is unsafe
 * (traversal, backslashes, NUL, undecodable escapes).
 */
export function parsePath(pathname: string): string[] | null {
	if (pathname.includes("\\") || pathname.includes("\0")) return null;
	let decoded: string;
	try {
		decoded = decodeURIComponent(pathname);
	} catch {
		return null;
	}
	if (decoded.includes("\0") || decoded.includes("\\")) return null;
	if (decoded.includes("..") && /(?:^|\/)\.\.(?:\/|$)/.test(decoded)) return null;
	const parts = decoded.split("/").filter((p) => p !== "");
	if (parts.some((p) => p === "." || p === ".." || p.includes("\0"))) return null;
	return parts;
}
