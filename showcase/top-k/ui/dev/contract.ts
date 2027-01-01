// Holds the mock to ../contracts/openapi: every request body and every answer is checked against it, so the page can't be
// built against something the services don't do.
import { readFileSync } from "node:fs";
import path from "node:path";
import { Ajv2020, type ValidateFunction } from "ajv/dist/2020.js";
import { parse } from "yaml";

const apis = ["board", "stand-in"].map((name) => ({ name, doc: parse(readFileSync(path.resolve(import.meta.dirname, `../../contracts/openapi/${name}.yaml`), "utf8")) }));
const ajv = new Ajv2020({ strict: false, validateFormats: false, allErrors: true });
apis.forEach(({ name, doc }) => ajv.addSchema(doc, name));

const pointer = (...parts: string[]) => parts.map((p) => `/${p.replaceAll("~", "~0").replaceAll("/", "~1")}`).join("");
const paths = apis.flatMap(({ name, doc }) => Object.keys(doc.paths).map((template) => ({ api: name, doc, template, pattern: new RegExp(`^${template.replace(/\{\w+\}/g, "[^/]+")}$`) })));
const compiled = new Map<string, ValidateFunction>();

function check(at: string, value: unknown): string | null {
  let validate = compiled.get(at);
  if (!validate) compiled.set(at, (validate = ajv.compile({ $ref: at })));
  return validate(value) ? null : ajv.errorsText(validate.errors).slice(0, 600);
}

export interface Operation {
  template: string;
  requestWrong(body: unknown, query: URLSearchParams): string | null;
  answerWrong(status: number, body: unknown): string | null;
}

export function operation(method: string, requestPath: string): Operation | null {
  const found = paths.find((p) => p.pattern.test(requestPath));
  const op = found?.doc.paths[found.template][method.toLowerCase()];
  if (!found || !op) return null;
  const at = `${found.api}#${pointer("paths", found.template, method.toLowerCase())}`;
  const named = (ref: string) => ref.split("/").at(-1)!;
  return {
    template: found.template,
    requestWrong(body, query) {
      const allowed = (op.parameters ?? []).map((p: { $ref?: string; in?: string; name?: string }) => (p.$ref ? found.doc.components.parameters[named(p.$ref)] : p)).filter((p: { in: string }) => p.in === "query").map((p: { name: string }) => p.name);
      const unknown = [...query.keys()].find((k) => !allowed.includes(k));
      if (unknown) return `there is no parameter ${unknown}`;
      if (!op.requestBody) return body === undefined ? null : "this operation takes no body";
      return check(at + pointer("requestBody", "content", "application/json", "schema"), body);
    },
    answerWrong(status, body) {
      if (status >= 400) return check(`${found.api}#${pointer("components", "schemas", "Problem")}`, body);
      const answer = op.responses[status];
      if (!answer) return `no answer ${status} in the contract`;
      if (answer.$ref) return check(`${found.api}${answer.$ref}${pointer("content", "application/json", "schema")}`, body);
      return answer.content["application/json"] ? check(at + pointer("responses", String(status), "content", "application/json", "schema"), body) : null;
    },
  };
}
