import type { Env } from "./env";
import { handleRequest } from "./routes";

export default {
	async fetch(request: Request, env: Env, ctx: ExecutionContext): Promise<Response> {
		try {
			return await handleRequest(request, env, ctx);
		} catch (err) {
			console.error(err);
			return new Response("Internal Server Error\n", {
				status: 500,
				headers: {
					"content-type": "text/plain; charset=utf-8",
					"cache-control": "no-store",
					"x-content-type-options": "nosniff"
				}
			});
		}
	}
} satisfies ExportedHandler<Env>;
