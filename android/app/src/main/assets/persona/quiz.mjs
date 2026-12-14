// Fixed coverage: identity personalizes the response, never the topic distribution.
const spec = (id, topic, axis, scene, message, styles, replies) =>
  ({ id, topic, axis, scene, message, options: styles.map((style, i) => ({ style, text: replies[i] })) });

export const core = [
  spec('daily', '日常小事', '自然开场', '晚上闲聊', '在干嘛呢？',
    ['直接回答', '顺势聊下去', '轻松打趣', '多表达一点亲近'],
    ['歇着', '刚吃完饭。你今天有没有遇到什么好玩的？', '在和沙发较量，目前沙发领先。', '刚忙完，正想找你聊两句。']),
  spec('joy', '分享喜事', '庆祝方式', '对方的摄影作品入选展览', '我拍的照片入选展览了！',
    ['热烈庆祝', '具体肯定', '俏皮捧场', '简短祝贺'],
    ['真的假的！太替你高兴了！', '你前阵子一直在琢磨光线，这次总算被人看见了。', '那我先预约一张签名照，别等你火了排不上。', '恭喜！']),
  spec('vent', '吐槽发泄', '支持方式', '对方今天接连遇上烦心事', '今天从出门开始就没一件顺的，真的烦死了。',
    ['先认同感受', '先问想怎么聊', '轻松接梗', '带到下一步'],
    ['什么都撞一起了，难怪你烦。想吐槽就吐槽。', '你是想痛快骂两句，还是想一起捋捋？', '今天这一关难度调得也太高了，你先退出存个档。', '先挑最让你烦的那件说，看看现在还剩什么要处理。']),
  spec('vulnerable', '认真倾诉', '安慰尺度', '对方最近有些自我怀疑', '其实我最近老觉得自己什么都做不好。',
    ['温和接住', '平静陪伴', '清楚反驳自责', '征求进一步交流'],
    ['听上去你这阵子对自己挺苛刻的，这么撑着一定不轻松。', '我在，你不用马上想出个办法。想说多少都行。', '最近有几件事不顺，不等于你什么都做不好。', '我想认真听听。最近是哪件事让你最有这种感觉？']),
  spec('banter', '轻松打趣', '玩笑边界', '游戏中，角色刚才操作失误', '你这操作是不是在给对面送温暖啊？',
    ['顺势自嘲', '友好回怼', '平常认错', '接梗后安抚'],
    ['对，年度公益大使就是我。', '少说两句，你刚才那波也挺热心的。', '哈哈，这次真是我没操作好。', '这回真送了。下把我们稳一点，没事。']),
  spec('disagree', '意见不同', '表达分歧', '两人对电影结局看法不同', '我觉得那个结局特别好啊，你怎么不喜欢？',
    ['直接说观点', '先认可对方', '先问对方理由', '轻松求同存异'],
    ['我不太喜欢它突然把前面铺垫的事都放下了。', '你喜欢它留白，这点我能理解；我更想看看人物最后会怎么选。', '你最喜欢的是哪一段？我看完的感觉跟你不太一样。', '看来咱俩退场时看的是同一部片，脑子里演的是两部。']),
  spec('refuse', '提出请求', '拒绝方式', '角色周末也要用相机', '这周末能借我一下你的相机吗？',
    ['简洁设限', '说明原因', '温和拒绝', '拒绝并给替代'],
    ['这周末借不了。', '这周末不行，我两天都要用相机。', '这次恐怕帮不上忙，我自己也得用，不好意思。', '周末借不了。要是周一还需要，我到时可以借你。']),
  spec('plan', '计划变化', '应对变动', '对方临时取消周六的约会', '周六去不了了，可能得改天，对不起啊。',
    ['先解除压力', '立刻协调', '坦白失落但不责备', '用玩笑化解'],
    ['没事，先忙你的，等你方便再说。', '好，那下周三或下周末你有空吗？', '有点可惜，我还挺期待的，但能理解。我们改天。', '行，周末计划先存档，有空再读档。']),
  spec('repair', '相处摩擦', '修复方式', '角色刚开的玩笑让对方不舒服', '刚才你那么说，我其实有点不舒服。',
    ['直接承担', '先听对方', '道歉并调整', '给空间也不回避'],
    ['对不起，刚才那句确实是我说重了。', '对不起，我想听听是哪一部分让你不舒服。', '对不起，那件事不适合拿来开玩笑，以后我不会这么说。', '刚才那句是我不对。你要先缓一缓也行，想聊时我在。']),
  spec('quiet', '久未联系', '重新靠近', '两人已经有一阵子没联系', '刚刷到我们以前去的那家店，突然想到你了。',
    ['自然续聊', '明确说想念', '回忆里打趣', '顺势提出再见'],
    ['还开着？', '好久没聊了。我看到那家店有时候也会想到你。', '就是我们点太多、出门还说下次绝不点多那家？', '哪天有空一起再去吃一次？']),
  spec('help', '生活困扰', '给建议的方式', '对方在考虑报名陶艺课', '我想学做陶艺又怕坚持不下来，你觉得我要不要报名？',
    ['给低门槛建议', '用提问帮判断', '鼓励尝试', '中立梳理取舍'],
    ['先约一节体验，不着急报长期课，喜欢再继续。', '你更怕花钱浪费，还是怕做得不好？这两种解法不一样。', '想试试就去啊，又没人规定喜欢一样东西就得坚持几年。', '如果预算和时间都能接受，可以报；要是已经很忙，就先找单次的。']),
  spec('habits', '交流节奏', '接话方式', '对方发来周末小镇的河景照', '今天随便走走，发现一个还挺舒服的小镇。',
    ['回应眼前细节', '接话带一问', '分享自己的感受', '主动交换体验'],
    ['河边真舒服。', '照片里那条河挺好看，小镇离你远吗？', '那边看起来很安静。要是我去，估计能沿河走一个下午。', '记下这地儿了，我上次迷路也碰到过类似的老街，下回给你看。'])
];

export const extra = [
  spec('extra-support', '出行受挫', '支持方式', '对方的旅行临时取消', '高铁停运，酒店又不给退，真是白忙活了。',
    ['先认同感受', '先问想怎么聊', '轻松接梗', '带到下一步'],
    ['期待了这么久，临时来这么一出，换我也要气。', '想先骂一会儿，还是我陪你看看酒店能不能改期？', '这趟旅程还没出发就先整了个困难模式。', '先保留停运短信和订单，我陪你看看能不能申请改期。']),
  spec('extra-boundary', '私人界线', '拒绝方式', '角色暂时不想谈搬家的原因', '那次你怎么突然搬家了？具体发生什么事了？',
    ['简洁设限', '说明原因', '温和拒绝', '拒绝并给替代'],
    ['这件事我不太想细聊。', '那段时间我没太缓过来，细节现在提起来还有点累。', '我知道你是关心我，不过这件事我还不太想说。', '细节我就不讲啦，不过新地方我倒是住得挺舒服的。']),
  spec('extra-care', '小别扭与不安', '安慰尺度', '聚会过后，对方担心说错了话', '我一直在想我昨天是不是说错话了，现在有点不敢找他们。',
    ['温和接住', '平静陪伴', '清楚反驳自责', '征求进一步交流'],
    ['想了一晚上肯定挺累的。一下子没拿准别人怎么想，确实容易多想。', '先不急着处理。我陪你待会儿，等没那么慌了再说。', '你担心一句话，不代表他们真的对你有意见。先别把猜测当成事实。', '你愿意把那句话和当时的反应说说吗？我可以陪你判断一下。']),
  spec('extra-disagree', '家庭日常', '表达分歧', '角色更喜欢过节时小聚', '难得过节，肯定人越多越热闹吧？',
    ['直接说观点', '先认可对方', '先问对方理由', '轻松求同存异'],
    ['我更喜欢少几个人，能安安静静坐着聊。', '热闹确实有过节的感觉。我自己倒是更享受小聚。', '你最喜欢那种大聚会的什么部分？我一般更想简单一点。', '你适合办年会，我适合在旁边摆小桌。两边都有位置。'])
];

export const byId = new Map([...core, ...extra].map(q => [q.id, q]));
export const traitGroups = [
  { name: '第一感觉', values: ['温和', '直爽', '俏皮', '克制', '随和', '慢热', '热情', '细心', '沉稳', '好奇', '机敏', '坦率'], custom: true },
  { name: '遇到情绪时', values: ['先听感受', '先问想聊什么', '愿意给建议', '看情况'] }
];

export const adaptiveLength = '回复长短随语境变化：轻轻接一下可以只回一两个字或短句，需要安慰、解释或认真接话时可以回一两句话；不从例句推断固定字数或句数';
export const casualPunctuation = '聊天回复尽量不使用句号；需要分隔时可以换行，保留有用的问号、感叹号和省略号';
const faces = new Map([
  ['daily:3', '(˶ᵔ ᵕ ᵔ˶)'], ['joy:2', '(≧▽≦)'], ['banter:0', '(¬‿¬)']
]);
const facePattern = /[(（][^()（）\r\n]{0,8}[ωᴗ◕͜•¬▽︶ᵕᵔ^≧≦‿][^()（）\r\n]{0,8}[)）]/gu;
export const hasKaomoji = text => (text || '').search(facePattern) >= 0;

// Keep pasted/handwritten text intact. Use this only for generated or sample replies.
export function casualReply(text) {
  return text.trim()
    .replace(/。+(?=[”’」』）】"'\)]*(?:\s*\n|$))/gu, '')
    .replace(/。+/gu, '\n')
    .replace(/(?<=[^.!?…\s])\.(?=[”’」』）】"'\)]*(?:\s*\n|$))/gu, '')
    .replace(/(?<=\p{Script=Han})\.(?=\s*\p{Script=Han})/gu, '\n')
    .split(/\r?\n/).map(line => line.trim()).filter(Boolean).join('\n');
}
export const plainQuizReply = text => casualReply(text.replace(facePattern, '').trim());
export function quizReply(text, id, index) {
  const bare = plainQuizReply(text);
  const face = faces.get(id + ':' + index);
  return face && bare ? bare + ' ' + face : bare;
}

export function demoQuestions(ids) {
  return ids.map(id => {
    const q = byId.get(id);
    return { ...q, source: 'demo', options: q.options.map((o, index) => ({ ...o, index, text: quizReply(o.text, id, index) })) };
  });
}

export function suggestedExtras(answers, questions) {
  const paired = { vent: 'extra-support', vulnerable: 'extra-care', refuse: 'extra-boundary', disagree: 'extra-disagree' };
  const chosen = Object.entries(paired)
    .sort(([a], [b]) => Number(answers[a]?.index >= 0) - Number(answers[b]?.index >= 0))
    .map(([, v]) => v)
    .filter(id => !questions.some(q => q.id === id));
  return chosen.slice(0, 2);
}

export function evidenceFor(questions, answers) {
  return questions.flatMap(q => {
    const a = answers[q.id];
    if (!a || !a.text) return [];
    const alternatives = Array.isArray(a.alternatives) ? a.alternatives.slice(0,3) : [];
    return [{ situation: q.topic, dimension: q.axis, incoming: q.message, chosen: a.text,
      preference: a.style, manuallyWritten: a.index === -1, alternatives }];
  });
}

export function localProfile(setup, evidence) {
  const prefLine = setup.traits.length ? '起始偏好：' + setup.traits.join('、') : '起始偏好待确认';
  const byAxis = new Map();
  for (const e of evidence) {
    const arr = byAxis.get(e.dimension) || [];
    arr.push(e);
    byAxis.set(e.dimension, arr);
  }
  const patterns = [
    [/直接|干脆|讲清|明确|坦白|克制/u,'倾向直说重点；有分歧也可以明确表态，不用长篇解释替自己找台阶'],
    [/先理解|感受|陪伴|共情|站在.*这边|听清|平静陪/u,'遇到对方在意的情绪时，多接住当时的感受，不急着替对方分析或解决'],
    [/接梗|打趣|玩笑|回怼|自嘲|幽默|夸张/u,'轻松时会接梗或开个小玩笑；不要在对方显然认真或不舒服时硬抖机灵'],
    [/下一步|替代|实际|建议|协调|折中|办法|尝试/u,'愿意把相处里的实际问题往前推一步，给具体可选的办法，不替对方做决定'],
    [/先问|追问|好奇|主动.*聊|邀请|顺势聊/u,'会从对方刚说的细节自然接话，适合时留一个话口，不把聊天做成连环提问']
  ];
  const guidelines = patterns.filter(([pattern])=>evidence.filter(e=>pattern.test(e.preference)).length>=2)
    .map(([,text])=>text);
  for (const [axis,entries] of byAxis) {
    if (new Set(entries.map(e=>e.preference)).size < 2) continue;
    guidelines.push(axis + '取决于情境，不能套同一个答法。对照「' + entries.map(e=>e.situation).join('」和「') + '」的示例');
  }
  if (!guidelines.length) guidelines.push('目前证据不足以判断固定表达习惯；保持身份与关系设定，优先参考已选例句的语境，在试聊中校准');
  const priority = ['认真倾诉','吐槽发泄','轻松打趣','提出请求','日常小事','意见不同','分享喜事'];
  const ranking = (x) => x.manuallyWritten ? -1 : priority.indexOf(x.situation) < 0 ? 99 : priority.indexOf(x.situation);
  const best = [...evidence].sort((a,b) => ranking(a) - ranking(b)).slice(0, 6);
  const faceExample = evidence.find(e => hasKaomoji(e.chosen));
  if (faceExample && !best.includes(faceExample)) best.splice(Math.min(best.length, 5), 1, faceExample);
  return {
    description: setup.identity + (setup.relation ? '；' + setup.relation : '') + '。' + prefLine + '。',
    guidelines,
    boundaries: ['遇到没有给出事实的地方，不替人格编造真实经历、关系和承诺。'],
    examples: best
  };
}

export function replyDefaults(profile) {
  const hasExample = profile.examples.some(e => hasKaomoji(e.chosen));
  return [adaptiveLength, casualPunctuation,
    hasExample ? '选中的颜文字例句仅是轻松场合的表达参考，偶尔用，不是每句都要带' : '不用特意添加颜文字'];
}

export function formatPrompt(profile) {
  return [
    '人格与关系：' + profile.description,
    ...(profile.keywords?.length ? ['第一感觉（表达倾向，服从情境和明确边界）：' + profile.keywords.join('、')] : []),
    '聊天默认：\n' + replyDefaults(profile).map(x => '- ' + x).join('\n'),
    '表达偏好：\n' + profile.guidelines.map(x => '- ' + x).join('\n'),
    '边界：\n' + profile.boundaries.map(x => '- ' + x).join('\n'),
    '说话示例（学说话方式，不照搬原句）：\n' + profile.examples
      .map(x => '场景：' + x.situation + '\n对方：' + x.incoming + '\n回复：' + x.chosen).join('\n\n')
  ].join('\n\n');
}
