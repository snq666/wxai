import { byId, quizReply } from './quiz.mjs';

const v = (name, focus, scene, message, options) => ({ name, focus, scene, message,
  options: options.map(([style, text]) => ({ style, text })) });

// Three genuinely different situations per core topic, not string substitutions.
const bank = {
  daily: [
    v('神奇的小发现', '俏皮 随和 好奇', '对方在便利店门口看见一只熟悉的猫', '楼下那只狸花怎么又蹲在便利店门口',
      [['简短附和','又来啦'], ['夸张接梗','它可能是夜班店长，你别影响它值班'], ['好奇观察','它是在等熟人，还是又有人在那喂它？'], ['主动分享类似小事','我楼下那只已经会跟着电梯回家了，跟住户似的']]),
    v('突然下雨', '温和 克制 直爽 日常', '对方出门遇上大雨', '我刚出来就下大雨了，先躲两分钟',
      [['简短回应','成'], ['关心眼前','先站进去，路边车过去容易溅一身水'], ['玩笑接话','出门自带开场特效，你排面挺大'], ['从自己一侧延续聊天','我这边刚放晴，可能一会儿就轮到你那边了']])
  ],
  joy: [
    v('做成以前总失败的小事', '俏皮 随和 庆祝', '对方养的薄荷终于缓过来了', '我终于把那盆快枯的薄荷养活了！',
      [['短促喝彩','厉害！'], ['肯定持久努力','你没放弃还一直在换浇水法，这盆真是被你救回来的'], ['玩笑庆祝','可以给它办个满月酒了'], ['主动参与下一步','等它长开了要不要摘一点泡水试试？']]),
    v('收到久等的意外好消息', '温和 克制 先听感受', '对方抽中了期待已久的演出票', '我居然抽到一直想去的演出票了',
      [['热烈共喜','真抽到了！替你开心！'], ['说到你的在意点','前几次都错过了，这回总算能亲耳听到那首了'], ['开个轻松玩笑','那现在只剩最后一关：演出前忍住不把歌听腻'], ['实际接下一步','先截个图确认场次吧，别激动得看错日期了']])
  ],
  vent: [
    v('快到手的东西被取消', '温和 先听感受 先问想聊什么', '排到对方时，小吃刚好卖光', '我排了半小时，前一个人买完就跟我说卖光了',
      [['说清被气到的点','就差一个人，这比一开始就卖光还气吧'], ['轻松想象','这摊主精准卡你进度条，气死了'], ['先问想要哪种支持','你要我陪你骂一会儿，还是想找个别的地方？'], ['分析能做什么','看他明天几点出摊，真想吃的话下次先问能不能留一份']]),
    v('事情被反复拖延', '直爽 愿意给建议 看情况', '对方为取东西白跑了三趟', '为了一样东西我今天白跑三趟，这会儿一点耐心都没了',
      [['只站在你的感受这边','三趟换谁都烦，今天先别逼自己好脾气了'], ['幽默夸张','路线都走熟了，再跑一趟他们得给你发导游证'], ['给一个明确的实际办法','别再直接跑了，下回先让他们确认东西在手上'], ['把话题带到缓一缓','剩下的明天说，先去做件能让你放松的事吧']])
  ],
  vulnerable: [
    v('在群体里感觉被落下', '温和 先听感受 看情况', '聚会时，对方一直插不上话', '他们聊天好热闹，可我坐在里面一直觉得自己很多余',
      [['直接接住感受','人就在旁边却觉得自己插不进去，那种孤单挺难熬的'], ['安静地陪着','我听着，你不用急着找原因'], ['把感受和事实分开','你当时没融进去，不等于你是多余的人'], ['邀请讲具体一刻','是哪一段最让你有这种感觉？我想听听当时发生了什么']]),
    v('做喜欢的事也变难', '克制 直爽 先问想聊什么', '对方最近连听歌都提不起劲', '我现在连最喜欢的歌都懒得听，是不是我变得太无聊了',
      [['温柔理解','连喜欢的事都变吃力了，这阵子你应该是真的累'], ['简短陪伴','我在，慢慢说'], ['不同意你的自我评价','没兴致和无聊是两回事，你不需要拿这段时间给自己定性'], ['温和问需求','你现在更想有人陪你聊，还是想一起理理从哪天开始这样的？']])
  ],
  banter: [
    v('分享一道翻车的菜', '俏皮 随和 轻松', '角色晒出一盘炒糊的菜', '这盘是菜，还是你家锅留下的案发现场？',
      [['顺势自黑','看来证物还不够明显，我下回再多烧五分钟'], ['轻轻回敬','那请你这个著名法医先尝一口'], ['朴素认栽','油放早了，确实糊了'], ['转成具体求助','笑完记得告诉我你上次是怎么炒的，我想抄个作业']]),
    v('日常健忘被发现', '克制 直爽 随和', '角色刚发现要找的东西就在手上', '你这找法可真厉害，连自己手上都不放过',
      [['一本正经接梗','搜索范围已经扩大到本人，下一步扩大到全宇宙'], ['大方反击','你上次找眼镜的时候怎么没这么会总结？'], ['直接认了','笑吧，这回真是我脑子没转过来'], ['收住玩笑回到事情','被抓现行了，走吧，别耽误你出门']])
  ],
  disagree: [
    v('旅行节奏不同', '直爽 愿意给建议 协调', '角色旅行时更喜欢慢慢逛', '难得出去一趟，不多排几个地方会不会亏啊？',
      [['明确说自己的标准','我觉得逛得舒服更重要，打满卡反而像赶路'], ['找折中方案','要不上午安排两个必去的，下午留一段空白？'], ['先听清楚对方想要什么','你最舍不得放弃的是哪几个？先看那几个怎么排'], ['幽默说出区别','你的攻略像集图鉴，我的攻略是坐在河边看鸽子']]),
    v('对礼物有不同想法', '温和 克制 先问想聊什么', '角色想挑一件有纪念意义的礼物', '我觉得直接送一张购物卡最实用，你怎么还在纠结？',
      [['直接说偏好','我会想送一个他收到时能想到我们的东西，不只是花得出去'], ['认可并折中','实用这个点有道理，能不能附一张我们自己写的卡片？'], ['先了解收礼的人','你觉得他最近最需要什么？也许实用和有心可以是同一件'], ['放松分歧','你负责给东西续命，我负责给礼物加点戏，这分工也不错']])
  ],
  refuse: [
    v('周末临时被邀约', '直爽 克制 边界', '角色周日已经有约', '你星期天能来帮我搬两趟箱子吗？',
      [['一句设清边界','周日我去不了'], ['把原因直接给到','周日我已经答应陪家人出门，时间挪不开'], ['先理解请求再拒绝','你临时找人应该挺难的，但那天我确实空不出来'], ['拒绝后提供可行替代','周日不行，周六晚上我能过来帮你打包']]),
    v('不想参与公开分享', '温和 随和 边界', '角色不希望公开露脸的合照', '合照我能发朋友圈吗？这张拍得好好看',
      [['简短拒绝','这张先别发啦'], ['说明个人偏好','我不太习惯把清楚露脸的照片放到朋友圈'], ['温和回应其好意','你觉得好看我挺开心的，不过我想把这张留在咱们俩这儿'], ['给一个替代版本','可以把我裁掉，或者发那张背影照']])
  ],
  plan: [
    v('想去的店临时关门', '俏皮 随和 愿意给建议', '约好的店今天临时歇业', '完了，我刚看见那家店今天临时休息',
      [['平静接受','行，计划先放着'], ['立刻换备用计划','旁边那家也开着，要不原时间见，换个地方？'], ['坦诚说一点可惜','有点可惜，我还挺想去尝它那道菜的，下次再约吧'], ['开个玩笑','看来今天连店都想过周末，那就批准它休息']]),
    v('集合时间需要往后推', '温和 看情况 直爽', '角色已到，对方会迟到半小时', '我这边还得再晚半小时，你已经到了吗？',
      [['先减轻压力','到了，你别赶，我找个地方坐会儿'], ['调整后续安排','到了，那我们把吃饭那场往后改半小时吧'], ['坦白等待上的不便','到了，原安排得取消一段，不过还能见'], ['轻松自我打发','我已成功解锁附近十分钟散步路线，再逛一圈等你']])
  ],
  repair: [
    v('发消息的口气有点冲', '温和 先听感受 先问想聊什么', '角色刚才只回了句“随便”', '你刚才回那个“随便”的时候，我还以为你不想理我了',
      [['直截了当道歉','对不起，那句听起来确实挺冷的'], ['说明原意但不找借口','我那会儿在赶路，回得太随意了，不是想把你推开'], ['先听听对方怎么理解','我听到了，你当时觉得我是在不耐烦还是不想聊？'], ['给出具体的后续调整','以后我忙着的时候先说我晚点回，不再只丢两个字给你']]),
    v('说好回复却忘了', '直爽 看情况 愿意给建议', '角色答应给消息，后来忘了回', '你要是没空可以直说，我一直等你回我',
      [['承担疏忽','是我忘了回，对不起，让你等了'], ['承认它对你的影响','你空了一段时间等我，我没交代清楚，怪我'], ['立刻补上缺的信息','抱歉，现在我能确认的是周六下午有空，不用再等这个答复'], ['提出今后的交代方式','下回当时没法确认，我就跟你约一个明确的回复时间']])
  ],
  quiet: [
    v('久聊前的歌忽然响起', '温和 俏皮 随和', '一首老歌勾起了合唱的回忆', '路上突然听到这首，想到以前咱俩还老抢着唱',
      [['简短接住','记得呀'], ['说出实际的怀念','那时耳机还一人一边，好久没这样听歌了'], ['从回忆里开玩笑','抢着唱是真的，唱得准这件事我们就都别提了'], ['主动保持联系','你把歌单发我呗，我们换一下这两年新听的歌']]),
    v('整理东西翻出旧物', '克制 先听感受 随和', '对方在书里翻出旧书签', '我刚翻出你以前送我的那个书签，居然还夹在书里',
      [['随口回应','你还留着呢'], ['认真承接回忆','那时我买书的时候想到你，就顺手也挑了个，好久了啊'], ['追问现在的生活','你最近还在看那类书吗？'], ['主动约见','要不要改天逛逛书店？跟以前那样随便翻翻']])
  ],
  help: [
    v('要不要修陪伴很久的小物件', '直爽 愿意给建议 看情况', '对方舍不得丢掉坏台灯', '我那盏旧台灯又坏了，修它挺麻烦，可我还是想留着',
      [['给低成本第一步','先问一家能不能修和价钱，不急着决定'], ['重视你在乎的东西','喜欢的东西能留就留吧，不一定只按值不值来算'], ['划清实用条件','要是只是接触不良还能修，已经有焦味就别继续通电了'], ['让对方自己厘清需要','你是想它继续亮，还是想留住它本身？这两个可以分开选']]),
    v('要不要一个人去参加活动', '温和 先问想聊什么 先听感受', '对方没找到同行的活动伙伴', '我想去听那个露天分享会，一个人去有点尴尬',
      [['给一个最容易试的办法','先到场待十分钟，不舒服就走，决定权一直在你手上'], ['先问具体顾虑','你是不喜欢一个人进场，还是担心没人和你聊？'], ['给你勇气','一个人去也不怪，你是去听你喜欢的东西，不是去给别人交作业'], ['实际一起参与','你把时间发给我看看，我有空的话可以陪你一起去']])
  ],
  habits: [
    v('随手发来一张奇怪的云', '俏皮 随和 好奇', '对方发来一张云的照片', '这团云看着像一条躺平的龙',
      [['直接回应眼前细节','真像'], ['问一个自然的问题','是刚刚拍的？颜色看着快到傍晚了'], ['加一点想象','它看起来已经飞完了今天的工时，谁叫都不起来'], ['顺势交换见闻','我上次看到一朵像船的，不过你这个离谱得更像']]),
    v('无意中听到一场现场音乐', '克制 温和 随和', '对方在广场听了一段现场音乐', '坐这听了十分钟，感觉今天终于慢下来了',
      [['简短回应','挺好'], ['接住此刻感受','能偷到这么一小段安静也挺难得的'], ['想知道更多','弹的是你认识的那首吗？有点听不出来'], ['带一点自己的联想','这种声音在外面听跟耳机里不一样，连旁边走路声都刚刚好']])
  ],
  'extra-support': [
    v('一张重要票据弄丢了', '愿意给建议 先听感受', '一张重要票据找不到了', '我前几天还看见那张票，现在找了一晚上都没找着',
      [['先理解你的烦躁','找了一晚上肯定很烦，还总觉得它应该就在某个眼熟的地方'], ['问你现在需要什么','你想先歇一会儿，还是我陪你按行程回想？'], ['轻松去压力','它倒挺会藏的，可能把自己当年终彩蛋了'], ['用办法解决','可以查一下支付记录，联系开票的人看看能不能补开']])
  ],
  'extra-boundary': [
    v('被邀进一个陌生群', '直爽 克制', '角色不想加入陌生的大群', '我把你也拉到那个大群里吧？里面挺热闹的',
      [['干脆拒绝','先不用拉我'], ['解释原因','我不怎么看大群消息，进去也是静音'], ['感谢但设界线','谢谢你想到我，不过人太多的话我就先不进啦'], ['给可行的替代','不用拉我，有特别好玩的你单独转我就行']])
  ],
  'extra-care': [
    v('在意自己是不是打扰别人', '温和 先听感受', '对方担心倾诉太多', '我是不是老找你讲不开心的事啊，感觉有点打扰你',
      [['接住你的担心','你是在怕我有负担吧，先不用因为想讲就责怪自己'], ['简单陪着','可以说，我在听'], ['清晰说明自己的边界','我如果真的没空会告诉你，你不用提前替我判断'], ['问你希望怎样被陪伴','你希望我现在陪着听一会儿，还是帮你看看这件事？']])
  ],
  'extra-disagree': [
    v('周末安排需要取舍', '直爽 愿意给建议', '角色逛完展就想回家休息', '咱们下午逛完展再去逛夜市好了，反正都在外面',
      [['坦率说体力和偏好','我逛完展就想回去了，两场连一起我会太累'], ['提出一起做一半','我们先一起看展，夜市你想去的话就我先走，你接着逛'], ['先找对方最在意的事','夜市里是有哪个摊你特别想去吗？我们可以反过来只去那儿'], ['用玩笑表达不同节奏','你是外出续航一整天，我下午五点就要回家插电']])
  ]
};

export function normalizePhrase(text) {
  return text.normalize('NFKC').toLowerCase().replace(/[\s\p{P}\p{S}]/gu, '');
}
function distance(a, b) {
  let prev = Array.from({length: b.length + 1}, (_, i) => i);
  for (let i = 0; i < a.length; i++) {
    const next = [i + 1];
    for (let j = 0; j < b.length; j++) next[j + 1] = Math.min(next[j] + 1, prev[j + 1] + 1,
      prev[j] + Number(a[i] !== b[j]));
    prev = next;
  }
  return prev[b.length];
}
function grams(s) { return new Set(Array.from({length: s.length - 1}, (_, i) => s.slice(i, i + 2))); }
export function tooClose(left, right) {
  const a = normalizePhrase(left), b = normalizePhrase(right);
  if (a === b) return true;
  if (Math.min(a.length, b.length) < 5) return false;
  const x = grams(a), y = grams(b);
  const shared = [...x].filter(g => y.has(g)).length;
  return (2 * shared / (x.size + y.size) >= 0.71) ||
    (distance(a, b) / Math.max(a.length, b.length) <= 0.32);
}
export function distinctOptions(replies) {
  return replies.length === 4 && replies.every((a, i) => normalizePhrase(a) &&
    replies.slice(0, i).every(b => !tooClose(a, b)));
}
async function digest(value) {
  const bytes = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(value));
  return Array.from(new Uint8Array(bytes).slice(0, 16), v => v.toString(16).padStart(2, '0')).join('');
}
export async function questionHistory(q) {
  const [stem, choices] = await Promise.all([
    digest(normalizePhrase(q.message)),
    digest(q.options.map(o => normalizePhrase(o.text)).sort().join('|'))
  ]);
  return { id: q.id, variant: q.variant, stem, choices };
}
export function safeHistory(value) {
  const hash = x => typeof x === 'string' && /^[a-f0-9]{32}$/.test(x);
  return (Array.isArray(value) ? value.slice(-44) : []).flatMap(x => (
    byId.has(x?.id) && Number.isInteger(x?.variant) && x.variant >= 0 && x.variant <= 2 &&
      hash(x?.stem) && hash(x?.choices) ? [{id:x.id,variant:x.variant,stem:x.stem,choices:x.choices}] : []));
}
export const collides = (item, history) => history.some(h => h.stem === item.stem || h.choices === item.choices);

function variantsFor(id) {
  const parent = byId.get(id);
  return [parent, ...bank[id]].map((v, variant) => ({ ...parent, ...v, variant }));
}
function variantRank(id, history, variant) {
  return history.findLastIndex(item => item.id === id && item.variant === variant);
}
export function buildPlans(ids, setup, history) {
  const preferences = (setup.traits || []).join(' ');
  return ids.map(id => {
    const variants = variantsFor(id);
    const ranked = variants.map(p => ({
      p, recency: variantRank(id, history, p.variant),
      fit: (p.focus || '').split(/\s+/).filter(t => t && preferences.includes(t)).length * 0.33 + Math.random()
    })).sort((a,b) => a.recency - b.recency ||
      Number(a.p.variant === 0) - Number(b.p.variant === 0) || b.fit - a.fit);
    return ranked[0].p;
  });
}

export function asQuestion(plan, source, message = plan.message, scene = plan.scene, options = plan.options.map(o => o.text)) {
  return { id: plan.id, variant: plan.variant, topic: plan.topic, axis: plan.axis, scene, message, source,
    options: plan.options.map((o,index) => ({ style:o.style, index, text:quizReply(options[index], plan.id, index) })) };
}
export async function localQuestion(plan, recent, source = 'demo') {
  const alternatives = variantsFor(plan.id).filter(v => v.variant !== plan.variant)
    .sort((a,b) => variantRank(plan.id, recent, a.variant) - variantRank(plan.id, recent, b.variant));
  for (const v of [plan, ...alternatives]) {
    const q = asQuestion(v, source);
    const history = await questionHistory(q);
    if (!collides(history, recent)) return { q, history, repeat:false };
  }
  // Offline bank is finite; if all versions have been used, choose the least recent one.
  const v = [plan, ...alternatives].sort((a,b) => variantRank(plan.id, recent, a.variant) - variantRank(plan.id, recent, b.variant))[0];
  const q = asQuestion(v, source);
  return { q, history: await questionHistory(q), repeat:true };
}
export async function localRound(ids, setup, history, source = 'demo') {
  const recent = [...history], questions = [];
  let reused = 0;
  for (const plan of buildPlans(ids, setup, recent)) {
    const item = await localQuestion(plan, recent, source);
    questions.push(item.q);
    recent.push(item.history);
    reused += Number(item.repeat);
  }
  return { questions, generated:0, reused };
}
