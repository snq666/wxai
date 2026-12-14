import { fulfill } from './mobile-api.mjs';
import { core, traitGroups, suggestedExtras, evidenceFor, localProfile, formatPrompt, replyDefaults } from './quiz.mjs';
import { questionHistory, safeHistory, distinctOptions, tooClose } from './variety.mjs';
import { axes, events, phase, newRelationship, restoreRelationship, snapshotRelationship,
  tickRelationship, applyEvent, cleanLearning, upsertExample } from './relationship.mjs';

const $ = id => document.getElementById(id);
const el = (tag, value, className) => {
  const e = document.createElement(tag);
  if (value != null) e.textContent = value;
  if (className) e.className = className;
  return e;
};
const ids = core.map(q => q.id);
const screens = ['setup', 'quiz', 'review', 'result'];
let config = null;
let afterSettings = null;
let setup, questions = [], answers = {}, index = 0, selected = null, profile;
let editingCardNumber = 0;
let quizVersion = 0;
let generating = false, previewing = false;
let reusedInQuiz = 0;
let rerolling = false;
const optionState = new Map();
const maxGroups = 12;
let relationState = newRelationship(), chatTurns = [], learned = [];
let hasResultForQuiz = false;
const traits = new Map();
const firstChips = new Set();
const firstKeywords = () => [...new Set([...firstChips, ...$('first-impression').value.split(/[、，,；;\n]+/u).map(x=>x.trim()).filter(Boolean)])];
const historyKey = 'wxai-persona-question-fingerprints-v1';
let recentMemory = [];

function recentQuestions() {
  try {
    const stored = JSON.parse(localStorage.getItem(historyKey) || 'null');
    if (stored && Date.now() - stored.at < 7 * 24 * 60 * 60 * 1000) {
      return safeHistory(stored.items);
    }
  } catch { /* Use tab memory if the browser blocks storage. */ }
  return recentMemory;
}
async function rememberRound(round) {
  const seen = recentQuestions();
  recentMemory = safeHistory([...seen, ...await Promise.all(round.map(questionHistory))]);
  try { localStorage.setItem(historyKey, JSON.stringify({at:Date.now(),items:recentMemory})); }
  catch { /* Fingerprints stay in memory for this tab. */ }
}

function page(name, focus = true) {
  const current = name === 'review' ? 'quiz' : name;
  for (const item of screens) $(item + '-screen').hidden = item !== name;
  document.querySelectorAll('[data-step]').forEach(step => {
    if (step.dataset.step === current) step.setAttribute('aria-current', 'step');
    else step.removeAttribute('aria-current');
  });
  window.scrollTo(0, 0);
  if (focus) $(name === 'quiz' ? 'question-title' : name + '-title')?.focus({ preventScroll: true });
}

function notice(id, value, error = false) {
  $(id).textContent = value || '';
  $(id).hidden = !value;
  $(id).classList.toggle('error', error);
}

function refreshNativeInfo() {
  let info = {}; try { info = JSON.parse(WxPersona.info()); } catch {}
  config = info.configured ? { native:true } : null;
  $('open-settings').textContent = info.configured ? '接口已填写' : '接口设置';
  $('active-profile').hidden = !info.active;
}
function showSettings() { WxPersona.configure(); }
$('open-settings').addEventListener('click', showSettings);
window.personaConfigChanged = refreshNativeInfo;
window.personaApplied = () => { refreshNativeInfo(); notice('export-notice','已应用：微信 AI 的自动回复将使用这张人格卡，开关未改变。'); };

for (const group of traitGroups) {
  const field = el('fieldset', null, 'trait-group');
  field.append(el('legend', group.custom ? '第一感觉 · 最多 3 个关键词' : group.name));
  const options = el('div', null, 'trait-options');
  const status = el('p', '', 'keyword-count');
  function syncKeywords() {
    const keys = firstKeywords(), full = keys.length >= 3;
    for (const b of options.children) {
      b.setAttribute('aria-pressed', String(firstChips.has(b.textContent)));
      b.disabled = full && !firstChips.has(b.textContent);
    }
    status.textContent = keys.length > 3 ? '超出上限，请保留最多 3 个关键词。'
      : '已选 ' + keys.length + ' / 3' + (full ? ' · 取消一个即可替换' : '');
    $('first-impression').setCustomValidity(keys.length > 3 ? status.textContent : '');
  }
  for (const value of group.values) {
    const button = el('button', value, 'chip');
    button.type = 'button';
    button.setAttribute('aria-pressed', 'false');
    button.addEventListener('click', () => {
      if (group.custom) {
        if (firstChips.has(value)) firstChips.delete(value);
        else if (firstKeywords().length < 3) firstChips.add(value);
        syncKeywords();
        return;
      }
      const active = traits.get(group.name) !== value;
      if (active) traits.set(group.name, value); else traits.delete(group.name);
      for (const child of options.children) child.setAttribute('aria-pressed', String(child === button && active));
    });
    options.append(button);
  }
  field.append(options);
  if (group.custom) {
    const label = el('label', '也可自填，用顿号分隔，与上方合计最多 3 个', 'custom-trait-label');
    label.htmlFor = 'first-impression';
    const input = el('input');
    Object.assign(input, { id: 'first-impression', maxLength: 68, placeholder: '例如：外冷内热、爱接梗' });
    input.addEventListener('input', syncKeywords);
    status.setAttribute('aria-live','polite');
    status.textContent = '已选 0 / 3';
    field.append(label, input, status);
  }
  $('traits').append(field);
}
for (const q of core) $('topics').append(el('li', q.topic));

async function api(action, data) { return fulfill({action, setup, ...data}); }
function mix(list) {
  const a = [...list];
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [a[j], a[i]] = [a[i], a[j]];
  }
  return a;
}
const shuffled = qs => qs.map(q => ({ ...q, options: mix(q.options) }));

function setWaiting(active) {
  generating = active;
  for (const id of ['start-ai', 'import-profile', 'make-profile', 'extra-quiz', 'review-back']) $(id).disabled = active;
}

async function start() {
  if (generating) return;
  if (!$('setup-form').reportValidity()) return;
  if (!config) { showSettings(); return; }
  const identity = $('identity').value.trim();
  if (!identity) {
    notice('setup-notice', '请填写人格身份，不要只输入空格。', true);
    $('identity').focus();
    return;
  }
  const keywords = firstKeywords();
  if (keywords.length > 3) { notice('setup-notice', '第一感觉最多选 3 个关键词。', true); return; }
  const startingTraits = [
    ['第一感觉', keywords.join('、')],
    ...[...traits].filter(([name]) => name !== '第一感觉')
  ].flatMap(([name, value]) => value ? [name + '：' + value] : []);
  setup = {
    identity, keywords,
    relation: $('relation').value.trim(),
    traits: startingTraits,
    seed: $('relation-seed').value
  };
  setWaiting(true);
  notice('setup-notice', 'AI 正在按你的设定编写 12 道题，并检查重复和过于相似的回复。');
  try {
    const recent = recentQuestions();
    const result = await api('quiz', { ids, recent });
    await rememberRound(result.questions);
    reusedInQuiz = result.reused || 0;
    questions = shuffled(result.questions);
    editingCardNumber = 0;
    answers = {};
    optionState.clear();
    hasResultForQuiz = false;
    index = 0;
    quizVersion++;
    notice('setup-notice', '');
    renderQuiz();
  } catch (e) {
    notice('setup-notice', '出题失败：' + e.message, true);
  } finally { setWaiting(false); }
}

$('setup-form').addEventListener('submit', e => { e.preventDefault(); void start(); });

function sourceLabel() {
  const reused = reusedInQuiz ? ' · 部分主题的未见备选题已用完' : '';
  const generated = questions.filter(q => q.source === 'ai').length;
  const fallback = questions.filter(q => q.source === 'fallback').length;
  return 'AI 出题 ' + generated + ' 道' + (fallback ? ' · ' + fallback + ' 道由本机备选题补齐' : '') + reused;
}

function toggleCustom(active, focus = true) {
  $('toggle-custom').setAttribute('aria-expanded', String(active));
  $('custom-area').hidden = !active;
  if (active && focus) $('custom-answer').focus();
}
function optionsFor(q) {
  if (!optionState.has(q.id)) optionState.set(q.id, {index:0, groups:[{options:q.options, source:'initial'}], drafts:new Map()});
  return optionState.get(q.id);
}
function currentDraft() {
  return { index:selected, text:selected === -1 ? $('custom-answer').value : '' };
}
function syncReroll() {
  const q = questions[index], state = optionsFor(q);
  $('option-groups').hidden = state.groups.length === 1;
  $('option-group-count').textContent = '第 ' + (state.index+1) + ' / ' + state.groups.length + ' 组';
  $('reroll').disabled = rerolling || state.groups.length >= maxGroups;
  $('previous-group').disabled = rerolling || state.index === 0;
  $('next-group').disabled = rerolling || state.index >= state.groups.length - 1;
  $('previous').disabled = rerolling || index === 0;
  for (const id of ['skip', 'toggle-custom', 'quit-quiz', 'custom-answer']) $(id).disabled = rerolling;
  for (const radio of $('choices').querySelectorAll('input')) radio.disabled = rerolling;
  $('choices').setAttribute('aria-busy', String(rerolling));
}
function syncChoices() {
  for (const radio of $('choices').querySelectorAll('input')) radio.checked = selected === Number(radio.value);
  $('next').hidden = selected !== -1;
  $('next').disabled = rerolling || selected !== -1 || !$('custom-answer').value.trim();
  notice('quiz-notice', '');
}
function renderQuiz(stay = false) {
  const q = questions[index];
  const optionSet = optionsFor(q);
  const prior = answers[q.id];
  const draft = optionSet.drafts.get(optionSet.index) || (prior?.group === optionSet.index ? prior : null);
  selected = draft?.index ?? null;
  $('quiz-persona').textContent = setup.identity;
  $('quiz-mode').textContent = sourceLabel();
  $('progress-text').textContent = '第 ' + (index + 1) + ' / ' + questions.length + ' 题' + (index >= ids.length ? ' · 追问' : '');
  $('quiz-progress').max = questions.length;
  $('quiz-progress').value = index + 1;
  $('topic').textContent = q.topic;
  $('scene').textContent = q.scene;
  $('scene').hidden = !q.scene;
  $('incoming').textContent = q.message;
  $('choices').replaceChildren();
  optionSet.groups[optionSet.index].options.forEach((option, i) => {
    const label = el('label', null, 'choice');
    const radio = el('input');
    Object.assign(radio, { type: 'radio', name: 'reply', value: String(option.index) });
    radio.addEventListener('click', () => {
      if (rerolling || questions[index]?.id !== q.id) return;
      selected = option.index;
      toggleCustom(false);
      saveAnswer();
    });
    label.append(radio, el('span', 'ABCD'[i], 'choice-letter'), el('span', option.text, 'choice-text'));
    $('choices').append(label);
  });
  $('custom-answer').value = selected === -1 ? draft.text : '';
  toggleCustom(selected === -1, false);
  $('next').textContent = index === questions.length - 1 ? '保存自填并完成' : '保存自填并继续';
  notice('reroll-notice', '');
  syncReroll();
  syncChoices();
  if (!stay) page('quiz');
}
function changeGroup(delta) {
  if (rerolling) return;
  const state = optionsFor(questions[index]), next = state.index + delta;
  if (next < 0 || next >= state.groups.length) return;
  state.drafts.set(state.index, currentDraft());
  state.index = next;
  renderQuiz(true);
}
$('previous-group').addEventListener('click', () => changeGroup(-1));
$('next-group').addEventListener('click', () => changeGroup(1));
async function reroll() {
  if (rerolling) return;
  const q = questions[index], state = optionsFor(q);
  if (state.groups.length >= maxGroups) return;
  if (!config) { showSettings(); return; }
  const previous = state.groups.flatMap(g => g.options.map(o => o.text));
  state.drafts.set(state.index, currentDraft());
  rerolling = true;
  syncReroll();
  syncChoices();
  notice('reroll-notice', '正在为同一道题生成四条不同风格的回复，原选项会保留。');
  let resultText = '', error = false;
  try {
    const result = (await api('reroll', { question: {topic:q.topic, scene:q.scene, message:q.message}, previous })).options;
    const texts = (Array.isArray(result) ? result : []).map(o => o.text);
    if (!distinctOptions(texts) || texts.some(t => previous.some(p => tooClose(t,p)))) {
      throw Error('没凑齐四条和旧选项不同的新回复，已保留原选项。');
    }
    state.groups.push({options:mix(result), source:'ai'});
    state.index = state.groups.length - 1;
    resultText = '已换一组，题目没变。可以用「上一组」比较。';
    if (state.groups.length >= maxGroups) resultText += '这道题已达到本轮的候选组数上限。';
  } catch (e) {
    error = true;
    resultText = e.message;
  } finally {
    rerolling = false;
    renderQuiz(true);
    notice('reroll-notice', resultText, error);
  }
}
$('reroll').addEventListener('click', () => void reroll());
function moveNext() {
  index++;
  if (index >= questions.length) return renderReview();
  renderQuiz();
}

$('toggle-custom').addEventListener('click', () => {
  selected = selected === -1 ? null : -1;
  toggleCustom(selected === -1);
  syncChoices();
});
$('custom-answer').addEventListener('input', syncChoices);
$('previous').addEventListener('click', () => {
  if (rerolling || index === 0) return;
  const state = optionsFor(questions[index]);
  state.drafts.set(state.index, currentDraft());
  index--;
  renderQuiz();
});
$('skip').addEventListener('click', () => {
  if (rerolling) return;
  optionsFor(questions[index]).drafts.clear();
  answers[questions[index].id] = { index: -2 };
  moveNext();
});
function saveAnswer() {
  if (rerolling) return;
  const q = questions[index];
  const state = optionsFor(q);
  const options = state.groups[state.index].options;
  if (selected === -1 && $('custom-answer').value.trim()) {
    answers[q.id] = { index: -1, group:state.index, text: $('custom-answer').value.trim(),
      style: '以手写回复作示例', alternatives:options.map(o=>o.text).slice(0,3) };
    state.drafts.delete(state.index);
    moveNext();
    return;
  }
  const picked = options.find(o => o.index === selected);
  if (!picked) { notice('quiz-notice', '请选择回复、自己写一句，或跳过。', true); return; }
  answers[q.id] = { ...picked, group:state.index, alternatives:options.filter(o=>o.index!==selected).map(o=>o.text) };
  state.drafts.delete(state.index);
  moveNext();
}
$('next').addEventListener('click', saveAnswer);

function reset() {
  editingCardNumber = 0;
  quizVersion++;
  notice('setup-notice', '');
  page('setup');
}
$('quit-quiz').addEventListener('click', () => {
  if (!Object.keys(answers).length || confirm('退出后，当前这轮作答不会保留。确定退出？')) reset();
});

function renderReview() {
  const hasExtra = questions.length > ids.length;
  const count = evidenceFor(questions, answers).length;
  $('review-title').textContent = hasExtra ? '追问也做完了' : '核心题做完了';
  $('review-count').textContent = '已选 ' + count + ' 个示例 / ' + questions.length + ' 道题';
  $('review-description').textContent = hasExtra
    ? '可以把作答整理成一张可编辑的人格卡。'
    : '可以直接生成人格卡，也可以用两个不同场景再确认一下表达偏好。';
  $('extra-quiz').hidden = hasExtra;
  notice('review-notice', '');
  page('review');
}
$('review-back').addEventListener('click', () => { index = questions.length - 1; renderQuiz(); });
$('extra-quiz').addEventListener('click', async () => {
  if (generating) return;
  const nextIds = suggestedExtras(answers, questions);
  if (!nextIds.length) return;
  setWaiting(true);
  notice('review-notice', '正在换两个场景生成追问。');
  try {
    const recent = recentQuestions();
    const focusAxes = {'extra-support':'vent','extra-boundary':'refuse','extra-care':'vulnerable','extra-disagree':'disagree'};
    const focus = nextIds.flatMap(id => {
      const q = questions.find(q => q.id === focusAxes[id]);
      const a = q && answers[q.id];
      return a?.style && a.index >= 0 ? [q.axis + '：本轮偏向' + a.style] : [];
    });
    const result = await api('quiz', { ids: nextIds, recent, focus });
    const qs = result.questions;
    await rememberRound(qs);
    reusedInQuiz += result.reused || 0;
    index = questions.length;
    questions.push(...shuffled(qs));
    renderQuiz();
  } catch (e) {
    notice('review-notice', '追问生成失败：' + e.message + ' 可以直接用已有答案生成人格卡。', true);
  } finally { setWaiting(false); }
});

function currentCard() {
  const lines = v => v.trim().split('\n').map(l => l.replace(/^[-•]\s*/, '').trim()).filter(Boolean);
  return {
    ...profile,
    description: $('card-description').value.trim(),
    guidelines: lines($('card-rules').value),
    boundaries: lines($('card-boundaries').value)
  };
}

function renderResult(result, resultSource, evidenceCount, notes, saved = null) {
  quizVersion++;
  profile = result;
  if (saved || !hasResultForQuiz) {
    relationState = saved ? restoreRelationship(saved.relationship) : newRelationship(setup?.seed);
    learned = saved ? cleanLearning(saved.learning) : [];
    chatTurns = [];
    $('observe-relation').checked = saved?.observeRelationship !== false;
  }
  hasResultForQuiz = !saved;
  $('return-quiz').hidden = Boolean(saved);
  $('result-meta').textContent = saved
    ? '已导入现有人格。继续试聊会从保存的关系状态和校准示例起步，不会导入旧聊天。'
    : resultSource + ' · 根据 ' + evidenceCount + ' 次选择生成初始人格，后续可以在试聊中继续校准。';
  $('card-description').value = profile.description;
  $('card-rules').value = profile.guidelines.join('\n');
  $('card-boundaries').value = profile.boundaries.join('\n');
  $('examples').replaceChildren();
  if (!profile.examples.length) $('examples').append(el('p', '本轮没有选中回复。', 'muted'));
  for (const entry of profile.examples) {
    const detail = el('details', null, 'example');
    detail.append(el('summary', entry.situation + (entry.manuallyWritten ? ' · 你手写的' : '')),
      el('p', '对方发来：' + entry.incoming), el('p', '角色回复：' + entry.chosen, 'example-reply'));
    $('examples').append(detail);
  }
  $('preview-in').value = '';
  $('preview-out').classList.remove('sr-only');
  notice('preview-out', '');
  notice('relation-status', '');
  notice('learning-status', '');
  hideCorrection();
  renderRelation();
  renderLearning();
  renderChat();
  notice('export-notice', '');
  notice('result-notice', notes);
  page('result');
}
$('make-profile').addEventListener('click', async () => {
  if (generating) return;
  const evidence = evidenceFor(questions, answers);
  if (evidence.length < 3) {
    notice('review-notice', '至少选中或手写 3 道题的回复，才有足够示例生成人格卡。可回去修改。', true);
    return;
  }
  let notes = '', source = '本地归纳', result = localProfile(setup, evidence);
  {
    setWaiting(true);
    notice('review-notice', '正在根据你的选择整理规则。');
    try {
      result = (await api('profile', { evidence })).profile;
      source = 'AI 整理';
    } catch (e) {
      notes = 'AI 整理失败，以下是本地草稿。' + e.message;
    } finally { setWaiting(false); }
  }
  renderResult({...result, identity:setup.identity, keywords:[...setup.keywords]}, source, evidence.length, notes);
});

$('copy-profile').addEventListener('click', async () => {
  try {
    const extra = learned.map(e=>'当你说：'+e.incoming+'\n回复参考：'+e.chosen+(e.note?'\n偏好说明：'+e.note:''));
    const runningStyle = [...extra,...relationState.boundaries.map(b=>'对方明确提出的边界：'+b)];
    WxPersona.copyText(formatPrompt(currentCard()) + (runningStyle.length ? '\n\n后续校准：\n'+runningStyle.join('\n\n') : ''));
    notice('export-notice', '已复制当前编辑后的设定。');
  } catch {
    notice('export-notice', '浏览器不允许使用剪贴板，可以点击「下载人格卡」。', true);
  }
});
function serializedCard() {
  const draft=currentCard();
  return JSON.stringify({schema:'wxai-persona-lab-v1', ...draft, chatDefaults:replyDefaults(draft),
    relationship:snapshotRelationship(relationState),learning:cleanLearning(learned),observeRelationship:$('observe-relation').checked},null,2);
}
$('export-profile').addEventListener('click', () => WxPersona.exportFile(serializedCard()));
$('apply-profile').addEventListener('click', () => {
  const draft = JSON.parse(serializedCard());
  if (editingCardNumber > 0) draft._editingLocalCard = editingCardNumber;
  WxPersona.applyCard(JSON.stringify(draft));
});
$('return-quiz').addEventListener('click', () => { quizVersion++; renderReview(); });
$('restart').addEventListener('click', reset);

function importCard(raw) {
  const valid = value => typeof value === 'string' ? value.trim() : '';
  const lines = (items, n, limit) => Array.isArray(items) ? items.map(valid).filter(Boolean).slice(0,n).map(x=>x.slice(0,limit)) : [];
  if (raw?.schema !== 'wxai-persona-lab-v1' || !valid(raw.description)) throw Error('不是可识别的人格卡。');
  const examples = (Array.isArray(raw.examples) ? raw.examples : []).slice(0,6).flatMap(item=>{
    const incoming=valid(item?.incoming).slice(0,120), chosen=valid(item?.chosen).slice(0,180);
    return incoming && chosen ? [{incoming,chosen,
      situation:valid(item.situation).slice(0,28) || '原有示例', dimension:valid(item.dimension).slice(0,28),
      preference:valid(item.preference).slice(0,40), manuallyWritten:item.manuallyWritten===true}] : [];
  });
  return {identity:valid(raw.identity).slice(0,120),keywords:lines(raw.keywords,3,68),
    description:valid(raw.description).slice(0,300),guidelines:lines(raw.guidelines,20,200),boundaries:lines(raw.boundaries,12,200),examples};
}
$('import-profile').addEventListener('click', () => WxPersona.importFile());
$('active-profile').addEventListener('click', () => WxPersona.activeCard());
window.personaImported = (text,active,number) => {
  try {
    const saved=JSON.parse(text), card=importCard(saved);
    editingCardNumber = active && Number.isSafeInteger(Number(number)) && Number(number)>0 ? Number(number) : 0;
    setup={identity:card.identity || card.description,keywords:card.keywords,relation:'',traits:[],seed:'new'};
    renderResult(card,'导入',0,active ? '这是手机里已应用的人格。再次应用才会更改自动回复。' : '',saved);
  } catch(e) { notice('setup-notice','导入失败：'+e.message,true); }
};
for (const [key,rule] of Object.entries(events)) {
  const option = el('option',rule.label);
  option.value = key;
  $('relation-event').append(option);
}
function renderRelation() {
  $('relation-phase').textContent = phase(relationState);
  $('trial-tone').textContent = '当下语气：' + ($('observe-relation').checked ? relationState.mood?.label || '平常' : '随当前消息');
  $('relation-metrics').replaceChildren();
  for (const axis of axes) {
    const v = relationState[axis.key];
    const item = el('div',null,'relation-metric');
    const label = el('strong',axis.label);
    const meter = el('meter');
    Object.assign(meter,{min:0,max:100,value:v,textContent:v+'/100'});
    meter.setAttribute('aria-label',axis.label);
    item.append(label,el('span',String(v),'metric-value'),meter,el('small',axis.hint));
    $('relation-metrics').append(item);
  }
  $('relation-log').replaceChildren();
  const logs = relationState.log.slice(-5).reverse();
  for (const item of logs) {
    const reason = item.manual ? '（手动模拟）' : item.quote ? '：“'+item.quote+'”' : '';
    $('relation-log').append(el('li',item.label+reason+(item.changes.length?' · '+item.changes.join('、'):' · 分数不变')));
  }
  if (!logs.length) $('relation-log').append(el('li','本轮还没有记录变化'));
  const boundaryList = $('relation-boundaries');
  boundaryList.replaceChildren();
  boundaryList.append(el('p',relationState.boundaries.length ? '明确边界：' : '还没有记录具体的对话边界。'));
  for (const [i, quote] of relationState.boundaries.entries()) {
    const item=el('div',null,'boundary-item');
    const remove=el('button','移除','quiet');
    remove.type='button';
    remove.setAttribute('aria-label','移除边界：'+quote);
    remove.addEventListener('click',()=>{
      relationState.boundaries=relationState.boundaries.filter((_,j)=>j!==i);
      renderRelation();
      notice('relation-status','已移除这条对话边界；初始人格里的边界未改。');
    });
    item.append(el('span',quote),remove);
    boundaryList.append(item);
  }
}
$('observe-relation').addEventListener('change', renderRelation);
$('simulate-relation').addEventListener('click', () => {
  tickRelationship(relationState);
  const item = applyEvent(relationState,{type:$('relation-event').value},{manual:true});
  renderRelation();
  notice('relation-status', item ? item.label + (item.changes.length ? ' · '+item.changes.join('、') : ' · 分数不变')
    : '没有待化解的摩擦，不需要重复记录修复。');
});

function hideCorrection() {
  $('correct-form').hidden = true;
  $('correct-reply').setAttribute('aria-expanded','false');
  $('correct-text').value='';
  $('correct-note').value='';
}
function renderChat() {
  $('chat-log').replaceChildren();
  $('chat-log').hidden = !chatTurns.length;
  for (const item of chatTurns.slice(-12)) {
    const box = el('div', null, 'chat-bubble '+item.role);
    box.append(el('b',item.role === 'user' ? '你' : '人格回复'),el('p',item.text));
    $('chat-log').append(box);
  }
  if (chatTurns.length) $('chat-log').scrollTop = $('chat-log').scrollHeight;
  $('reply-feedback').hidden = !chatTurns.length;
}
function renderLearning() {
  $('learned-count').textContent = '后续校准示例（'+learned.length+' 条）';
  $('learned-items').replaceChildren();
  $('remove-learned').hidden = !learned.length;
  for (const item of learned) {
    $('learned-items').append(el('p','当你说：'+item.incoming),el('p','希望的回复：'+item.chosen,'example-reply'));
    if (item.note) $('learned-items').append(el('p','说明：'+item.note,'small'));
  }
}
function learnReply(chosen,note) {
  const last = chatTurns.at(-2);
  if (!last || last.role !== 'user' || !chosen.trim()) return;
  learned = upsertExample(learned,last.text,chosen,note);
  hideCorrection();
  renderLearning();
  notice('learning-status','已保存为后续参考，不会覆盖初始人格。');
}
$('keep-reply').addEventListener('click', () => {
  const latest=chatTurns.at(-1);
  if (latest?.role==='assistant') learnReply(latest.text,'这条回复的表达方式符合预期');
});
$('correct-reply').addEventListener('click', () => {
  if (!$('correct-form').hidden) { hideCorrection(); return; }
  $('correct-reply').setAttribute('aria-expanded','true');
  $('correct-form').hidden=false;
  $('correct-text').focus();
});
$('correct-form').addEventListener('submit', e => {
  e.preventDefault();
  learnReply($('correct-text').value,$('correct-note').value);
});
$('remove-learned').addEventListener('click', () => {
  learned = learned.slice(0,-1);
  renderLearning();
  notice('learning-status','已移除最近一条校准。');
});

async function tryReply() {
  if (previewing) return;
  const message = $('preview-in').value.trim();
  if (!message) { notice('preview-out', '请先填一句想试聊的话。', true); return; }
  if (!config) { showSettings(tryReply); return; }
  const version = quizVersion;
  previewing = true;
  $('try-reply').disabled = true;
  $('preview-out').classList.remove('sr-only');
  notice('preview-out', '正在生成预览，不会发送微信消息。');
  try {
    const data = await api('preview', { message, profile: currentCard(), history:chatTurns.slice(-10),
      relationship:snapshotRelationship(relationState), learned, observe:$('observe-relation').checked });
    if (version !== quizVersion) return;
    chatTurns = [...chatTurns,{role:'user',text:message},{role:'assistant',text:data.text}].slice(-24);
    tickRelationship(relationState);
    const observe = $('observe-relation').checked;
    if (observe && data.mood) relationState.mood = data.mood;
    const items = (Array.isArray(data.events) ? data.events : []).filter(e=>observe || e.type==='boundary')
      .map(e=>applyEvent(relationState,e)).filter(Boolean);
    renderRelation();
    notice('relation-status',items.map(item=>item.label+(item.changes.length?' · '+item.changes.join('、'):' · 不扣分')).join('\n'));
    hideCorrection();
    notice('learning-status','');
    renderChat();
    if ($('preview-in').value.trim() === message) $('preview-in').value='';
    $('preview-out').classList.add('sr-only');
    notice('preview-out', data.text);
  } catch (e) {
    if (version === quizVersion) notice('preview-out', '试聊失败：' + e.message, true);
  } finally { previewing = false; $('try-reply').disabled = false; }
}
$('preview-form').addEventListener('submit', event => { event.preventDefault(); void tryReply(); });
refreshNativeInfo();
page('setup', false);
