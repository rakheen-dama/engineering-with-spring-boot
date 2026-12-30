// Holds the mock to ../contracts/openapi/public-api.yaml: every request body and every answer is checked against it, so the
// page can't be built against something the services don't do.
import { readFileSync } from "node:fs";
import path from "node:path";
import { Ajv2020, type ValidateFunction } from "ajv/dist/2020.js";
import { parse } from "yaml";

const api = parse(readFileSync(path.resolve(import.meta.dirname, "../../contracts/openapi/public-api.yaml"), "utf8"));
const ajv = new Ajv2020({ strict: false, validateFormats: false, allErrors: true });
ajv.addSchema(api, "api");

const pointer = (...parts: string[]) => parts.map((p) => `/${p.replaceAll("~", "~0").replaceAll("/", "~1")}`).join("");
const paths = Object.keys(api.paths).map((template) => ({ template, pattern: new RegExp(`^${template.replace(/\{\w+\}/g, "[^/]+")}$`) }));
const compiled = new Map<string, ValidateFunction>();

function check(at: string, value: unknown): string | null {
  let validate = compiled.get(at);
  if (!validate) compiled.set(at, (validate = ajv.compile({ $ref: `api#${at}` })));
  return validate(value) ? null : ajv.errorsText(validate.errors).slice(0, 600);
}

export interface Operation {
  template: string;
  role: "anyone" | "person" | "rider" | "driver" | "dispatcher";
  service: string;
  requestWrong(body: unknown, query: URLSearchParams): string | null;
  answerWrong(status: number, body: unknown): string | null;
}

export function operation(method: string, requestPath: string): Operation | null {
  const found = paths.find((p) => p.pattern.test(requestPath));
  const op = found && api.paths[found.template][method.toLowerCase()];
  if (!op) return null;
  const at = pointer("paths", found.template, method.toLowerCase());
  return {
    template: found.template, role: op["x-role"], service: op["x-service"],
    requestWrong(body, query) {
      const allowed = (op.parameters ?? []).filter((p: { in?: string }) => p.in === "query").map((p: { name: string }) => p.name);
      const unknown = [...query.keys()].find((k) => !allowed.includes(k));
      if (unknown) return `there is no parameter ${unknown}`;
      if (!op.requestBody) return body === undefined ? null : "this operation takes no body";
      return check(at + pointer("requestBody", "content", "application/json", "schema"), body);
    },
    answerWrong(status, body) {
      if (status >= 400) return check(pointer("components", "responses", "Problem", "content", "application/problem+json", "schema"), body);
      const answer = op.responses[status];
      if (!answer) return `no answer ${status} in the contract`;
      if (answer.$ref) return check(`${answer.$ref.slice(1)}${pointer("content", "application/json", "schema")}`, body);
      return answer.content ? check(at + pointer("responses", String(status), "content", "application/json", "schema"), body) : body === undefined ? null : "this answer has no body";
    },
  };
}
