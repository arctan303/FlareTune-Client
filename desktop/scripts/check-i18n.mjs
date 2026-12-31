import fs from 'node:fs';
import path from 'node:path';
import ts from 'typescript';

const CJK = /[㐀-鿿豈-﫿]/;
const SRC = path.resolve('src');
const RUST = path.resolve('src-tauri/src');
const PLACEHOLDER = /\{([A-Za-z_][A-Za-z0-9_]*)\}/g;

/** Legacy Chinese data sentinels stored by upstream catalogs; not UI copy. */
const DATA_SENTINEL_FILES = new Set(['src/core/unknownValues.ts']);

/** Rust file carrying the 5-language OAuth loopback result page templates. */
const RUST_ALLOWLIST = new Set(['src-tauri/src/loopback_pages.rs']);

const errors = [];
const warnings = [];

function walk(dir, filter, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walk(full, filter, out);
    else if (filter(full)) out.push(full);
  }
  return out;
}

function rel(file) {
  return path.relative(process.cwd(), file).replace(/\\/g, '/');
}

function placeholders(value) {
  return [...new Set([...value.matchAll(PLACEHOLDER)].map((m) => m[1]))].sort().join(',');
}

function forms(value) {
  return typeof value === 'string' ? [value] : Object.values(value ?? {});
}

/** Simplified-only characters that must not appear in the zh-Hant catalog. */
const SIMPLIFIED_ONLY = new Set(
  [...'这个为与说会设乐单辑请试删开关显隐选择语简体转证误载状态继继续暂调节队寻结没错时间长创动复键辅词译滚锁图传网络连务账号录权级别类数总计优随机环评论欢丝订阅频夹径无过丢损坏读写码换断绝许盘储释进缓质声输备驱戏齐双艺术组并员详检帮认应弃险销异溃装远临见荐发现历库标签归档搁迟预约闹钟报诊监采样轨']
);

/** Static named properties of an object literal, or null when the value is dynamic. */
function objectParamNames(node) {
  if (!node) return null;
  const expr = unwrap(node);
  if (!expr || !ts.isObjectLiteralExpression(expr)) return null;
  const names = new Set();
  for (const prop of expr.properties) {
    if (ts.isPropertyAssignment(prop) && (ts.isIdentifier(prop.name) || ts.isStringLiteral(prop.name))) {
      names.add(prop.name.text);
    } else if (ts.isShorthandPropertyAssignment(prop)) {
      names.add(prop.name.text);
    }
  }
  return names;
}

function unwrap(node) {
  let cur = node;
  while (cur && (ts.isAsExpression(cur) || ts.isSatisfiesExpression(cur) || ts.isParenthesizedExpression(cur))) {
    cur = cur.expression;
  }
  return cur;
}

function parseCatalog(file) {
  const text = fs.readFileSync(file, 'utf8');
  const sf = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true);
  const result = {};
  for (const stmt of sf.statements) {
    if (!ts.isVariableStatement(stmt)) continue;
    for (const decl of stmt.declarationList.declarations) {
      if (!ts.isIdentifier(decl.name)) continue;
      const init = unwrap(decl.initializer);
      if (!init || !ts.isObjectLiteralExpression(init)) continue;
      for (const prop of init.properties) {
        if (!ts.isPropertyAssignment(prop)) continue;
        const keyNode = prop.name;
        if (!ts.isStringLiteral(keyNode) && !ts.isIdentifier(keyNode) && !ts.isNoSubstitutionTemplateLiteral(keyNode)) continue;
        const key = keyNode.text;
        const val = prop.initializer;
        if (ts.isStringLiteral(val) || ts.isNoSubstitutionTemplateLiteral(val)) {
          result[key] = val.text;
        } else if (ts.isObjectLiteralExpression(val)) {
          const obj = {};
          for (const p of val.properties) {
            if (ts.isPropertyAssignment(p) && (ts.isIdentifier(p.name) || ts.isStringLiteral(p.name)) &&
                (ts.isStringLiteral(p.initializer) || ts.isNoSubstitutionTemplateLiteral(p.initializer))) {
              obj[p.name.text] = p.initializer.text;
            }
          }
          result[key] = obj;
        }
      }
    }
  }
  return result;
}

const messageFiles = walk(path.join(SRC, 'i18n/messages'), (f) => f.endsWith('.ts') && !f.endsWith('en.ts'));
const en = {};
for (const file of messageFiles) Object.assign(en, parseCatalog(file));
const catalogFiles = walk(path.join(SRC, 'i18n/locales'), (f) => f.endsWith('.ts'));
const catalogs = {};
for (const file of catalogFiles) {
  catalogs[path.basename(file, '.ts')] = parseCatalog(file);
}

// 1. Catalog consistency
const enKeys = new Set(Object.keys(en));
for (const [locale, catalog] of Object.entries(catalogs)) {
  const keys = new Set(Object.keys(catalog));
  for (const key of enKeys) {
    if (!keys.has(key)) errors.push(`${locale}: missing key ${JSON.stringify(key)}`);
  }
  for (const key of keys) {
    if (!enKeys.has(key)) errors.push(`${locale}: extra key ${JSON.stringify(key)}`);
  }
  for (const key of keys) {
    const value = catalog[key];
    if (!forms(value).length || forms(value).some((v) => !v.trim())) {
      errors.push(`${locale}: empty value for ${JSON.stringify(key)}`);
      continue;
    }
    if (typeof value === 'object' && (typeof value.one !== 'string' || typeof value.other !== 'string')) {
      errors.push(`${locale}: invalid plural object for ${JSON.stringify(key)}`);
    }
    for (const form of forms(value)) {
      if (placeholders(form) !== placeholders(key)) {
        errors.push(`${locale}: placeholder mismatch for ${JSON.stringify(key)} (${placeholders(form)} != ${placeholders(key)})`);
      }
    }
    const COGNATES = new Set([
      '{p0} 秒', '保存', '保存中…', '最大化', '最小化', '最近',
      '音量', '音量 {p0}%', '音量：{p0}%',
      '简体中文', '繁體中文', 'English', '日本語', '한국어',
      '512 MB', '1 GB', '2 GB', '5 GB',
    ]);
    // Japanese shares the kanji "音源" with Chinese; Korean does not.
    const JA_COGNATES = new Set([...COGNATES, '音源：']);
    const allowed = locale === 'ja' ? JA_COGNATES : COGNATES;
    if ((locale === 'ja' || locale === 'ko') && forms(value).some((v) => v === key) && !allowed.has(key)) {
      errors.push(`${locale}: untranslated value for ${JSON.stringify(key)}`);
    }
    const ENDONYMS = new Set(['简体中文', '繁體中文', 'English', '日本語', '한국어']);
    if (locale === 'zh-Hant' && !ENDONYMS.has(key) &&
        forms(value).some((v) => [...v].some((ch) => SIMPLIFIED_ONLY.has(ch)))) {
      errors.push(`zh-Hant: simplified character in value for ${JSON.stringify(key)}`);
    }
  }
}
for (const [key, value] of Object.entries(en)) {
  if (!forms(value).length || forms(value).some((v) => !v.trim())) {
    errors.push(`en: empty value for ${JSON.stringify(key)}`);
  }
  for (const form of forms(value)) {
    if (placeholders(form) !== placeholders(key)) {
      errors.push(`en: placeholder mismatch for ${JSON.stringify(key)}`);
    }
    const ENDONYMS = new Set(['简体中文', '繁體中文', 'English', '日本語', '한국어']);
    if (CJK.test(form) &&
        !['瓶身描绘的牡丹一如你初妆', '素胚勾勒出青花笔锋浓转淡'].includes(key) &&
        !ENDONYMS.has(key)) {
      errors.push(`en: CJK in value for ${JSON.stringify(key)}`);
    }
  }
}

// 2. Scan TS/TSX for CJK literals outside i18n and tests
const sourceFiles = walk(SRC, (f) => /\.(ts|tsx)$/.test(f) && !/\.test\.[jt]sx?$/.test(f));
const referencedKeys = new Set();
const cjkHits = [];

/**
 * Detect CJK literals that are catalog keys rather than UI copy:
 * - arguments to t() / translate() / showToast() / toastError() (including ternaries),
 * - values inside a MessageKey-typed declaration (or a local type carrying MessageKey),
 * - arguments to local functions declaring a MessageKey parameter.
 */
function makeKeyContextDetector(sf) {
  const keyTypes = new Set();
  for (const stmt of sf.statements) {
    if ((ts.isInterfaceDeclaration(stmt) || ts.isTypeAliasDeclaration(stmt)) &&
        /MessageKey/.test(stmt.getText(sf))) {
      keyTypes.add(stmt.name.text);
    }
  }
  const isKeyType = (typeNode) => {
    if (!typeNode) return false;
    const text = typeNode.getText(sf);
    return /MessageKey/.test(text) || [...keyTypes].some((n) => text.includes(n));
  };
  const typedVars = new Map(); // [start, end] -> true
  const keyFunctions = new Map(); // function name -> Set<argument index>
  const keyConstructors = new Map(); // class name -> Set<constructor argument index>
  const keyReturnFunctions = new Map(); // function name -> true
  const keyStateSetters = new Set(); // useState<...MessageKey...> setters
  const collect = (node) => {
    if ((ts.isVariableDeclaration(node) || ts.isParameter(node)) && isKeyType(node.type)) {
      typedVars.set(`${node.getStart(sf)}:${node.getEnd()}`, true);
    }
    if (ts.isVariableDeclaration(node) && ts.isArrayBindingPattern(node.name) &&
        node.initializer && ts.isCallExpression(node.initializer) &&
        node.initializer.expression.getText(sf) === 'useState') {
      const typeArg = node.initializer.typeArguments?.[0];
      if (typeArg && isKeyType(typeArg)) {
        for (const element of node.name.elements) {
          if (ts.isBindingElement(element) && ts.isIdentifier(element.name) &&
              element.name.text.startsWith('set')) {
            keyStateSetters.add(element.name.text);
          }
        }
      }
    }
    if (ts.isFunctionDeclaration(node) && node.name) {
      const indices = new Set();
      node.parameters.forEach((p, i) => {
        if (isKeyType(p.type)) indices.add(i);
      });
      if (indices.size) keyFunctions.set(node.name.text, indices);
      if (isKeyType(node.type)) keyReturnFunctions.set(node.name.text, true);
    }
    if (ts.isClassDeclaration(node) && node.name) {
      const ctor = node.members.find((m) => ts.isConstructorDeclaration(m));
      if (ctor) {
        const indices = new Set();
        ctor.parameters.forEach((p, i) => {
          if (isKeyType(p.type)) indices.add(i);
        });
        if (indices.size) keyConstructors.set(node.name.text, indices);
      }
    }
    ts.forEachChild(node, collect);
  };
  collect(sf);

  const isTypedKeyContainer = (node) => {
    let cur = node.parent;
    while (cur) {
      if (typedVars.has(`${cur.getStart(sf)}:${cur.getEnd()}`)) return true;
      if (ts.isReturnStatement(cur) && cur.parent) {
        let fn = cur.parent;
        while (fn && !ts.isFunctionDeclaration(fn) && !ts.isArrowFunction(fn) && !ts.isFunctionExpression(fn)) {
          fn = fn.parent;
        }
        if (fn && fn.name && keyReturnFunctions.has(fn.name.text)) return true;
      }
      cur = cur.parent;
    }
    return false;
  };

  /** Walk up through conditional / parenthesized / object-property wrappers to the enclosing call. */
  const keyCallIndex = (node) => {
    if (node.parent && ts.isPropertyAssignment(node.parent) &&
        (ts.isIdentifier(node.parent.name) || ts.isStringLiteral(node.parent.name)) &&
        node.parent.name.text === 'ariaLabelKey') {
      const options = node.parent.parent;
      const owner = options && ts.isObjectLiteralExpression(options) && options.parent &&
        ts.isCallExpression(options.parent) ? options.parent : null;
      return owner && owner.expression.getText(sf).endsWith('openContextMenu') ? 0 : null;
    }
    let cur = node;
    while (cur.parent &&
      (ts.isParenthesizedExpression(cur.parent) ||
       ts.isConditionalExpression(cur.parent) ||
       ts.isBinaryExpression(cur.parent) ||
       ts.isAsExpression(cur.parent) ||
       ts.isSatisfiesExpression(cur.parent) ||
       ts.isPropertyAssignment(cur.parent) ||
       ts.isObjectLiteralExpression(cur.parent))) {
      cur = cur.parent;
    }
    if (!cur.parent) return null;
    if (ts.isNewExpression(cur.parent)) {
      const idx = (cur.parent.arguments ?? []).indexOf(cur);
      if (idx >= 0 && keyConstructors.get(cur.parent.expression.getText(sf))?.has(idx)) return idx;
    }
    if (!ts.isCallExpression(cur.parent)) return null;
    const call = cur.parent;
    const idx = call.arguments.indexOf(cur);
    if (idx < 0) return null;
    const fn = call.expression.getText(sf);
    if (['t', 'translate', 'resolveMessage'].includes(fn) && idx === 0) return 0;
    if (['showToast', 'toastError', 'describeError'].includes(fn) && idx === 1) return 1;
    const localIndices = keyFunctions.get(fn);
    if (localIndices?.has(idx)) return idx;
    if (keyStateSetters.has(fn) && idx === 0) return 0;
    return null;
  };

  return (node) => keyCallIndex(node) !== null || isTypedKeyContainer(node);
}

for (const file of sourceFiles) {
  const r = rel(file);
  if (r.startsWith('src/i18n/') || DATA_SENTINEL_FILES.has(r)) continue;
  const text = fs.readFileSync(file, 'utf8');
  const sf = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true,
    file.endsWith('.tsx') ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
  const isKeyContext = makeKeyContextDetector(sf);

  function visit(node) {
    const line = sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1;
    const checkParams = (key, paramsNode) => {
      const expected = [
        ...new Set(
          forms(en[key] ?? '').flatMap((v) => [...v.matchAll(PLACEHOLDER)].map((m) => m[1]))
        ),
      ];
      if (!expected.length) return;
      if (paramsNode && !objectParamNames(paramsNode)) {
        warnings.push(`${r}:${line}: dynamic params object cannot be statically verified for ${JSON.stringify(key)}`);
        return;
      }
      const missing = !paramsNode ||
        expected.some((name) => !objectParamNames(paramsNode).has(name));
      if (missing) {
        errors.push(`${r}:${line}: missing params {${expected.sort().join(',')}} for ${JSON.stringify(key)}`);
      }
    };
    if (ts.isCallExpression(node)) {
      const fn = node.expression.getText(sf);
      if (['t', 'translate', 'resolveMessage'].includes(fn)) {
        const first = node.arguments[0];
        if (first && ts.isStringLiteral(first)) {
          referencedKeys.add(first.text);
          checkParams(first.text, node.arguments[1]);
        } else if (first && (ts.isBinaryExpression(first) || ts.isTemplateExpression(first))) {
          warnings.push(`${r}:${line}: dynamic t() key`);
        }
      } else if (['showToast', 'toastError'].includes(fn)) {
        const second = node.arguments[1];
        if (second && ts.isStringLiteral(second)) {
          referencedKeys.add(second.text);
          let paramsNode = null;
          const opts = unwrap(node.arguments[2]);
          if (opts && ts.isObjectLiteralExpression(opts)) {
            const prop = opts.properties.find((p) =>
              ((ts.isPropertyAssignment(p) || ts.isShorthandPropertyAssignment(p)) &&
                (p.name.text === 'params' || p.name.text === 'paramKeys' || p.name.text === 'paramLists'))
            );
            if (prop && ts.isPropertyAssignment(prop)) paramsNode = prop.initializer;
          }
          checkParams(second.text, paramsNode);
        }
      }
    }
    if (ts.isPropertyAssignment(node) &&
        (ts.isIdentifier(node.name) || ts.isStringLiteral(node.name)) &&
        node.name.text === 'ariaLabelKey' && ts.isStringLiteral(node.initializer) &&
        ts.isObjectLiteralExpression(node.parent)) {
      const paramsProp = node.parent.properties.find((p) =>
        (ts.isPropertyAssignment(p) || ts.isShorthandPropertyAssignment(p)) &&
        p.name.text === 'ariaLabelParams'
      );
      checkParams(node.initializer.text, paramsProp && ts.isPropertyAssignment(paramsProp) ? paramsProp.initializer : null);
    }
    let raw = null;
    if (ts.isJsxText(node)) raw = node.text;
    else if (ts.isStringLiteral(node)) raw = node.text;
    else if (ts.isNoSubstitutionTemplateLiteral(node)) raw = node.text;
    else if (ts.isTemplateHead(node) || ts.isTemplateMiddle(node) || ts.isTemplateTail(node)) raw = node.text;
    if (raw && isKeyContext(node) && (CJK.test(raw) || enKeys.has(raw))) {
      referencedKeys.add(raw);
    } else if (raw && CJK.test(raw)) {
      const line = sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1;
      cjkHits.push(`${r}:${line}: ${JSON.stringify(raw.trim().slice(0, 80))}`);
    }
    ts.forEachChild(node, visit);
  }
  visit(sf);
}

for (const hit of cjkHits) errors.push(`unmigrated CJK: ${hit}`);

// Key constant & error-code modules under src/i18n/ are catalog consumers, not catalog sources.
for (const name of ['src/i18n/keys.ts', 'src/i18n/errorMessages.ts', 'src/i18n/locales.ts']) {
  const file = path.resolve(name);
  if (!fs.existsSync(file)) continue;
  const text = fs.readFileSync(file, 'utf8');
  const sf = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true, ts.ScriptKind.TS);
  const collect = (node) => {
    if (ts.isStringLiteral(node) && CJK.test(node.text)) referencedKeys.add(node.text);
    ts.forEachChild(node, collect);
  };
  collect(sf);
}

// 3. Unknown / unused keys
for (const key of referencedKeys) {
  if (!enKeys.has(key)) errors.push(`unknown message key referenced: ${JSON.stringify(key)}`);
}
for (const key of enKeys) {
  if (!referencedKeys.has(key)) warnings.push(`unused key: ${JSON.stringify(key)}`);
}

// 4. Rust CJK scan (excluding test modules and whitelisted templates)
for (const file of walk(RUST, (f) => f.endsWith('.rs'))) {
  const r = rel(file);
  if (RUST_ALLOWLIST.has(r)) continue;
  const lines = fs.readFileSync(file, 'utf8').split(/\r?\n/);
  let inTest = false;
  lines.forEach((line, index) => {
    if (/^\s*#\[cfg\(test\)\]/.test(line)) inTest = true;
    if (inTest && /^}/.test(line)) inTest = false;
    if (!inTest && CJK.test(line)) errors.push(`${r}:${index + 1}: CJK in Rust source`);
  });
}

for (const w of warnings) console.warn(`WARN ${w}`);
if (errors.length > 0) {
  console.error(`FAIL i18n check: ${errors.length} error(s)`);
  for (const e of errors.slice(0, 60)) console.error(`  ${e}`);
  if (errors.length > 60) console.error(`  ... and ${errors.length - 60} more`);
  process.exit(1);
}
console.log(`PASS i18n check: ${enKeys.size} keys x 4 catalogs, 0 CJK outside allowlist`);
