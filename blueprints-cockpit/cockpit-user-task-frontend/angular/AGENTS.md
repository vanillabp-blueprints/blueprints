# cockpit-user-task-frontend-angular

The forms of the workflow module `loan-approval` for a VanillaBP Business Cockpit, in Angular: two
user tasks, a data entry which picks the form, a column of the task list. An npm project without
Java. It builds the micro-frontends, the UI jar and an nginx image. The backend with the API and
the application are separate projects. The OpenAPI file of the backend comes in through the git
submodule `backend/`.

Read
[the organisation-wide AGENTS.md](https://raw.githubusercontent.com/vanillabp-blueprints/.github/main/AGENTS.md)
first. It has the procedure, the reference structure and the list of things never to do.

## Placeholders

Replace all of these consistently. They are the same in every blueprint.

|     Placeholder     |                                                      Meaning                                                       |
|---------------------|--------------------------------------------------------------------------------------------------------------------|
| `loan-approval`     | workflow module id: the path `/wm/loan-approval/`, the folder in the UI jar, the start of every web component name |
| `loan_approval`     | BPMN process id, compared in both data entries                                                                     |
| `assessRisk`        | task definition of the first user task                                                                             |
| `checkDocuments`    | task definition of the second user task                                                                            |
| `cockpit-user-task` | blueprint id: the names of the backend repository, the UI jar and the image                                        |

`loan-approval` and `loan_approval` are in `src/loan-approval.ts` and in `package.json`
(`config`). The task definitions must be the ones of the BPMN file of the backend. If one is
wrong, the build does not fail. The data entry returns `undefined`, and the cockpit says that the
task has no form.

The names of the web components come from `elementName` in `src/loan-approval.ts`, which is
`createElementNames` of the kit. A name is the prefix of the workflow module id, the id of the
build and the BPMN process id, the task definition and the part, `form` for the area `all` and the name of the area for the others, for example `loan-approval-<build id>-loan-approval--assess-risk--form`. Never write a name by hand. Web components
share one registry per page, so two modules which define the same name break each other, and
the browser defines a name only once, so a new build needs new names to load without a reload of
the page. `npm run build` writes the module id and the build id into `src/bc-build.js` first.

## Core files

|                  File                  |                                                              Why it matters                                                              |
|----------------------------------------|------------------------------------------------------------------------------------------------------------------------------------------|
| `src/loan-approval.ts`                 | module id, process id, task definitions, entry names and web component names, in one place                                               |
| `src/data/user-task-form.ts`           | data entry `UserTaskForm`. Plain TypeScript, it must never import Angular or a form                                                      |
| `src/data/user-task-list.ts`           | data entry `UserTaskList`, the column `details.riskAssessment`                                                                           |
| `src/forms/assess-risk-form.ts`        | visual entry `AssessRiskForm`. It exports nothing, evaluating it defines the web components                                              |
| `src/forms/check-documents-form.ts`    | visual entry `CheckDocumentsForm`                                                                                                        |
| `src/shared/input-form.ts`             | the four components of a form (`all`, `body`, `information`, `actions`) and the messages between them                                    |
| `src/shared/angular-element.ts`        | an Angular component as a web component: one application, no zone.js, the style in each shadow root                                      |
| `src/shared/api.ts`                    | `loanApproval`, the one instance of the generated `UserTasksApi` and `ResponseError`; base URL `/wm/loan-approval` from the OpenAPI file |
| `src/entries.ts`                       | the entry point of `ng build`: one `import()` per entry, so each entry becomes an ES module of its own                                   |
| `scripts/ng-build.mjs`                 | `ng build` without its last step, so the chunk with Angular keeps its name from build to build                                           |
| `scripts/write-manifest.mjs`           | `bc-manifest.json` from the list of outputs of the Angular CLI; deletes `main-<hash>.js` unless a chunk imports it                       |
| `test/framework-chunk.test.js`         | builds twice and checks that the name of the chunk with Angular stays                                                                    |
| `test/browser/user-task-forms.test.js` | the browser tests, with areas and with `all` only                                                                                        |

## Boilerplate files

|             File             |                                                                 Purpose                                                                 |
|------------------------------|-----------------------------------------------------------------------------------------------------------------------------------------|
| `package.json`               | the scripts, and in `config` the module id, the jar coordinates and the image name                                                      |
| `angular.json`               | `ng build` with the `application` builder: no `index.html`, no polyfills, the list of outputs in `browser-stats.json`                   |
| `tsconfig.json`              | for `ng build`, which checks types and templates; `paths` holds the aliases `@loan-approval`, `@shared`, `@gui-client` and `@generated` |
| `src/shared/index.ts`        | what the other directories import as `@shared`                                                                                          |
| `scripts/check-imports.mjs`  | fails `npm run build` on an import with `../`; import through an alias instead                                                          |
| `scripts/fetch-openapi.mjs`  | copies the OpenAPI file from the submodule and checks that it names a server                                                            |
| `scripts/write-bc-build.mjs` | writes `src/bc-build.js`, the module id from `package.json` and the build id, before the type check                                     |
| `src/bc-build.d.ts`          | the types of `src/bc-build.js`, which is written for every build and not checked in                                                     |
| `openapi-ts.config.mjs`      | the options of `@hey-api/openapi-ts`, the generator of the API client                                                                   |
| `.gitmodules`                | the submodule `backend`, the backend repository which owns the OpenAPI file                                                             |
| `scripts/build-ui-jar.mjs`   | the UI jar and its pom                                                                                                                  |
| `scripts/build-image.mjs`    | the nginx image                                                                                                                         |
| `scripts/start.mjs`          | placeholder for the dev shell                                                                                                           |
| `src/shared/texts.ts`        | the texts in English and German                                                                                                         |
| `src/shared/style.ts`        | the styles, put into each shadow root                                                                                                   |
| `docker/Dockerfile`          | the nginx image                                                                                                                         |
| `docker/nginx.conf`          | serves `/loan-approval/`, the manifest without caching, JavaScript and JSON with gzip                                                   |
| `test/browser/page.js`       | the test page with `createModuleHost`                                                                                                   |
| `test/browser/server.js`     | serves the test page and `dist/micro-frontends` below `/wm/loan-approval/`                                                              |

## Adding this blueprint to an existing project

1. If the workflow module has no frontend project yet, copy this one and replace the placeholders.
   If it has one, take the files below `src`, the scripts it lacks and `openapi-ts.config.mjs`.
2. Each user task gets a visual entry in `src/forms/` and a line in the table of
   `src/data/user-task-form.ts`. Add the entry to `src/entries.ts` and to the list in
   `scripts/write-manifest.mjs`. A form with one input field can use `defineInputForm`.
   A larger one writes its four web components itself, the same way.
3. Each value for the task list needs a column in `src/data/user-task-list.ts`, and the backend
   has to put the value into `details` with its `@UserTaskDetailsProvider`.
4. Point the submodule in `.gitmodules` at your backend repository
   (`git submodule add <url> backend`), set `config.openapi` in `package.json` to the OpenAPI file
   inside it, and delete `config.openapiInMonorepo`. If your cockpit has a types library of its
   own, replace `@vanillabp/bc-module-kit` with it.
5. Keep the data entries free of Angular. `npm run check:entries` fails otherwise.
6. Never add zone.js, and never give a component `styles` or `styleUrl`. zone.js would patch the
   page of the cockpit. Keep state in signals. Angular writes the styles of a component into the
   shadow root of its web component, but this module draws the data to read with
   `NgComponentOutlet`. A component created that way makes Angular write every style of the
   module into the `<head>` of the cockpit's page as well. Put styles into `src/shared/style.ts`.
7. The selector of an Angular component must not be the name of a web component of this module.
   The host element would become that web component.

## Verifying

```bash
npm ci
npx playwright install chromium-headless-shell
npm run build
npm test
```

`npm run build` needs the OpenAPI file: the submodule `backend/` filled
(`git submodule update --init`), the backend directory next to this one in the monorepo, or
`OPENAPI_FILE`. `bc-check-entries` has to pass. It runs inside `npm run build`. Every browser test has
to pass, the ones with areas and the ones with `all` only.

Do not report success without having run this.
