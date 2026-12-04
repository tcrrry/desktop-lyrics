const fs=require('node:fs');
const vm=require('node:vm');
const assert=require('node:assert/strict');
const html=fs.readFileSync('app/src/main/assets/lyrics_overlay.html','utf8');
const context={translationMode:'bilingual',pronunciationEnabled:false,
  pairedPronunciationEnabled:true,japaneseFuriganaEnabled:true};
vm.createContext(context);
vm.runInContext(html.slice(html.indexOf('    const escapeHtml ='),html.indexOf('    function formatTime(')),context);
vm.runInContext(html.slice(html.indexOf('    function parseLrc('),html.indexOf('    function renderLyrics(')),context);
const lines=context.parseLrc('[00:01]君のとなり\n[00:05]未来へ向かう');
let aligned=context.attachTranslations(lines,'[00:01.1]kimi no tonari\n[00:05]mirai e mukau','pronunciation');
aligned=context.attachTranslations(aligned,'[00:01]在你身旁\n[00:05]走向未来');
assert.equal(aligned[0].pronunciation,'kimi no tonari');
assert.equal(aligned[1].translation,'走向未来');
assert.equal(context.attachTranslations(lines,'[00:15]unrelated','pronunciation')[0].pronunciation,'');
assert.ok(!context.lineHtml(aligned[0]).includes('line-pronunciation'));
context.pronunciationEnabled=true;
assert.match(context.lineHtml(aligned[0]),/kimi no tonari/);
assert.match(context.lineHtml(aligned[0]),/在你身旁/);
const rendered=context.lineHtml(aligned[0]);
assert.ok(rendered.indexOf('line-pronunciation')<rendered.indexOf('line-original'));
assert.ok(rendered.indexOf('line-original')<rendered.indexOf('line-translation'));
assert.equal(context.compactSupplement(aligned[0]),'在你身旁');
context.translationMode='original';
assert.equal(context.compactSupplement(aligned[0]),'');
context.translationMode='translated';
assert.equal(context.linePrimaryText(aligned[0]),'在你身旁');
assert.equal(context.compactSupplement(aligned[0]),'');
context.pronunciationEnabled=false;
assert.equal(context.compactSupplement(aligned[0]),'');
context.pronunciationEnabled=true;
assert.match(context.lineHtml({text:'君',pronunciation:'<img src=x onerror=alert(1)>'}),/&lt;img/);
assert.ok(!context.lineHtml({text:'君',pronunciation:'<img src=x onerror=alert(1)>'}).includes('<img'));
context.translationMode='bilingual';
const timedRuby={
  text:'未来へ',
  words:[{text:'未'},{text:'来へ'}],
  furigana:[[0,2,'みらい']]
};
const rubyHtml=context.originalLyricHtml(timedRuby,'compact-word');
assert.match(rubyHtml,/<ruby[^>]*>.*data-word="0"[^>]*>未<\/span>.*data-word="1"[^>]*>来<\/span><rt>みらい<\/rt><\/ruby>/);
assert.match(rubyHtml,/data-word="1" data-from="1" data-to="2">へ<\/span>/);
timedRuby.pairedPronunciation=[[0,2,'mi ra i'],[2,3,'e']];
timedRuby.pronunciation='mi ra i e';
const pairedHtml=context.lineHtml(timedRuby);
assert.match(pairedHtml,/lyric-pair-reading">mi ra i<\/span><span><ruby/);
assert.doesNotMatch(pairedHtml,/class="line-pronunciation"/);
context.pronunciationEnabled=false;
assert.match(context.originalLyricHtml(timedRuby,'word'),/<rt>みらい<\/rt>/);
assert.doesNotMatch(context.originalLyricHtml(timedRuby,'word'),/lyric-pair-reading/);
context.pronunciationEnabled=true;
context.pairedPronunciationEnabled=false;
assert.match(context.lineHtml(timedRuby),/line-pronunciation">mi ra i e/);
assert.match(context.lineHtml(timedRuby),/<rt>みらい<\/rt>/);
context.japaneseFuriganaEnabled=false;
assert.doesNotMatch(context.originalLyricHtml(timedRuby,'word'),/<ruby/);
console.log('PASS: pronunciation, translation, timed Ruby across token boundaries and HTML escaping');
