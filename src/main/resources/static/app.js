'use strict';

const $ = selector => document.querySelector(selector);
const cancelDialog = $('#cancel-dialog');
const createDialog = $('#create-dialog');
const createForm = $('#create-form');
const svgNS = 'http://www.w3.org/2000/svg';
const pageSize = 5;
let chinese = navigator.language.startsWith('zh');
let session, page, current, toastTimer, busy = false;

// The server owns the roster and all eligibility decisions. Only presentation is localized.
const t = (en, zh) => chinese ? zh : en;
const labels = {
  tagline: ['Campus events', '校园活动'], events: ['All events', '全部活动'],
  browse: ['Browse events', '浏览活动'], confirmed: ['Confirmed', '正式名单'],
  waitlist: ['Waitlist', '候补队列'], about: ['About this event', '活动简介'],
  keep: ['Keep my spot', '保留名额'], retry: ['Refresh', '刷新'],
  create: ['Create event', '创建活动'], cancel: ['Cancel', '取消'],
  name: ['Event name', '活动名称'], capacity: ['Capacity', '名额'],
  place: ['Location (optional)', '活动地点（选填）'], start: ['Starts at', '开始时间'],
  deadline: ['Registration closes', '报名截止时间'], description: ['Description (optional)', '活动简介（选填）'],
  loading: ['Loading events…', '正在加载活动…'], empty: ['No published events yet.', '暂无已发布的活动。']
};
const themes = new Map([
  [42, ['board', '桌游社', '学生活动中心 · 204 室', '选一款桌游，认识新朋友，一起学习游戏规则。欢迎新手和资深玩家参加。']],
  [43, ['pottery', '陶艺工作坊', '艺术中心 · 3 号工作室', '亲手捏制一个小陶碗。现场提供陶土和工具。']],
  [44, ['photo', '日落摄影漫步', '北门', '带上手机或相机，和我们一起在傍晚的校园里捕捉光影。']],
  [45, ['run', '校园跑步社', '田径场', '一起慢跑 5 公里，配速以能轻松聊天为准。']],
  [46, ['music', '开放麦之夜', '学生活动中心咖啡馆', '用五分钟的时间分享一首歌、一首诗或一个故事。']],
  [47, ['coffee', '咖啡与编程', '图书馆 · 2 号实验室', '带上笔记本电脑，两人一组完成一个小型网页项目。']]
]);
const theme = event => themes.get(event.id) || ['ticket'];
const title = event => t(event.title, theme(event)[1] || event.title);

function localTime(value, showDay = false) {
  const date = new Date(value);
  const locale = t('en-US', 'zh-CN');
  const day = date.toLocaleDateString(locale, {
    weekday: showDay ? 'short' : undefined,
    year: date.getFullYear() === new Date().getFullYear() ? undefined : 'numeric',
    month: 'short', day: 'numeric'
  });
  return day + ' · ' + date.toLocaleTimeString(locale, {hour: 'numeric', minute: '2-digit'});
}

async function request(url, method = 'GET', data) {
  const headers = {};
  if (method !== 'GET') headers['X-CSRF-Token'] = session.csrfToken;
  if (data) headers['Content-Type'] = 'application/json';
  const response = await fetch(url, {
    method, headers, cache: 'no-store', body: JSON.stringify(data),
    signal: AbortSignal.timeout(15000)
  });
  const payload = await response.json();
  if (!response.ok) throw new Error(payload.message || t('Please refresh and try again.', '请刷新后重试。'));
  return payload;
}

function notice(message) {
  clearTimeout(toastTimer);
  $('#notice').textContent = message;
  toastTimer = setTimeout(() => { $('#notice').textContent = ''; }, 3500);
}

async function run(task) {
  if (busy) return;
  busy = true;
  $('.error').hidden = true;
  $('#action').disabled = $('#student').disabled = $('#create').disabled = true;
  try {
    await task();
  } catch (error) {
    $('#error-message').textContent = error instanceof TypeError || error.name === 'TimeoutError'
      ? t('Cannot reach the event server. Check your connection.', '无法连接到活动服务器，请检查网络。')
      : error.message;
    $('.error').hidden = false;
    $('#empty').hidden = true;
    if (session?.user) $('#student').value = session.user.id;
  } finally {
    busy = false;
    $('#action').disabled = !$('.error').hidden;
    $('#student').disabled = $('#create').disabled = false;
  }
}

async function selectStudent(id) {
  session = await request('/session', 'POST', {userId: id});
  renderStudent();
}

async function browse(pageNumber, selectedId = current?.id) {
  const list = await request('/events?page=' + pageNumber + '&size=' + pageSize);
  const selected = list.content.find(e => e.id === selectedId) || list.content[0];
  current = selected ? await request('/events/' + selected.id) : null;
  page = list;
  render();
}

async function start() {
  session = await request('/session');
  if (!session.user && session.students.length) {
    const amy = session.students.find(user => user.id === 101);
    await selectStudent(amy?.id || session.students[0].id);
  }
  await browse(page?.page || 0);
}

function badge(person, element = document.createElement('span')) {
  element.className = 'avatar color-' + (person.id % 5);
  element.textContent = person.name.slice(0, 1).toUpperCase();
  element.setAttribute('aria-hidden', 'true');
  return element;
}

function renderStudent() {
  $('.switcher').hidden = !session?.user;
  $('#create').hidden = !session?.user;
  if (!session?.user) return;
  const select = $('#student');
  select.setAttribute('aria-label', t('Switch demo student', '切换演示学生'));
  $('.switcher').title = select.getAttribute('aria-label');
  select.replaceChildren(...session.students.map(person => new Option(person.name, person.id)));
  select.value = session.user.id;
  $('#student-name').textContent = session.user.name;
  badge(session.user, $('#student-badge'));
}

function renderList() {
  $('#previous').disabled = page.page === 0;
  $('#next').disabled = page.page >= page.totalPages - 1;
  $('.pager').hidden = page.totalPages < 2;
  $('#page').textContent = (page.page + 1) + ' / ' + page.totalPages;
  $('#event-list').replaceChildren(...page.content.map(event => {
    const button = document.createElement('button');
    const art = theme(event)[0];
    button.className = 'event ' + art;
    button.dataset.id = event.id;
    button.setAttribute('aria-current', String(event.id === current?.id));
    const picture = document.createElementNS(svgNS, 'svg');
    picture.setAttribute('aria-hidden', 'true');
    picture.setAttribute('viewBox', '0 0 160 160');
    const use = document.createElementNS(svgNS, 'use');
    use.setAttribute('href', '/art.svg#' + art);
    picture.append(use);
    const text = document.createElement('span');
    const time = document.createElement('time');
    time.dateTime = event.startsAt;
    time.textContent = localTime(event.startsAt);
    text.append(title(event), time);
    button.append(picture, text);
    button.onclick = () => run(async () => {
      current = await request('/events/' + event.id);
      $('#browse').setAttribute('aria-expanded', 'false');
      renderEvent();
    });
    return button;
  }));
}

function roster(people, waiting) {
  const list = $(waiting ? '#waiting' : '#confirmed');
  list.replaceChildren(...people.map((person, index) => {
    const row = document.createElement('li');
    if (waiting) {
      const position = document.createElement('span');
      position.className = 'position';
      position.textContent = index + 1;
      row.append(position);
    }
    row.append(badge(person), person.name);
    if (person.id === session.user?.id) {
      const me = document.createElement('span');
      me.className = 'me';
      me.textContent = t('You', '我');
      row.append(me);
    }
    return row;
  }));
  if (!people.length) {
    const empty = document.createElement('li');
    empty.className = 'muted';
    empty.textContent = waiting ? t('No one is waiting.', '目前无人候补。') : t('No signups yet.', '目前无人报名。');
    list.append(empty);
  }
}

function registration(e) {
  const r = e.myRegistration;
  const confirmed = r?.status === 'CONFIRMED';
  const waiting = r?.status === 'WAITLISTED';
  const spots = e.capacity - e.confirmedCount;
  const full = !spots || e.waitlistCount > 0;
  const button = $('#action');
  button.hidden = !session.user || (!confirmed && !waiting && !e.registrationOpen);
  button.classList.toggle('join', !confirmed && !waiting);
  button.textContent = confirmed ? t('Cancel registration', '取消报名') : waiting ? t('Leave waitlist', '退出候补')
    : full ? t('Join waitlist', '加入候补') : t('Register', '立即报名');
  $('.registration').dataset.status = r?.status || 'NEW';
  $('#state-icon').setAttribute('href', confirmed ? '#check' : waiting || !e.registrationOpen ? '#clock' : '#ticket');
  $('#state').textContent = confirmed ? t('You’re confirmed', '已报名成功')
    : waiting ? t('You’re #' + r.position + ' on the waitlist', '你排在候补第 ' + r.position + ' 位')
    : !e.registrationOpen ? t('Registration closed', '报名已截止')
    : full ? t('All spots taken', '名额已满')
    : t(spots === 1 ? '1 spot left' : spots + ' spots left', '剩余 ' + spots + ' 个名额');
  $('#deadline').textContent = (e.registrationOpen ? t('Registration closes ', '报名截止于 ') : t('Registration closed ', '报名已于 '))
    + localTime(e.registrationDeadline) + (chinese && !e.registrationOpen ? ' 截止' : '');
}

function renderEvent() {
  $('article').hidden = !current;
  $('#empty').hidden = !!current;
  if (!current) return;
  const e = current;
  for (const row of document.querySelectorAll('.event')) {
    row.setAttribute('aria-current', String(Number(row.dataset.id) === e.id));
  }
  const [art, , place, description] = theme(e);
  $('.hero').className = 'hero ' + art;
  $('#art').setAttribute('href', '/art.svg#' + art + '-hero');
  $('#event-number').textContent = t('Event #', '活动 #') + e.id;
  $('#title').textContent = title(e);
  $('#date').textContent = localTime(e.startsAt, true);
  $('#date').dateTime = e.startsAt;
  $('#location').textContent = t(e.location, place || e.location);
  $('#location').parentElement.hidden = !e.location;
  $('.about').hidden = !e.description;
  $('#description').textContent = t(e.description, description || e.description);
  $('#confirmed-count').textContent = e.confirmedCount + ' / ' + e.capacity;
  $('#waiting-count').textContent = e.waitlistCount;
  registration(e);
  roster(e.confirmed, false);
  roster(e.waitlist, true);
}

function render() {
  document.documentElement.lang = t('en', 'zh-CN');
  document.title = 'Gather · ' + t(...labels.tagline);
  $('#language span').textContent = t('中文', 'English');
  $('#previous').setAttribute('aria-label', t('Previous page', '上一页'));
  $('#next').setAttribute('aria-label', t('Next page', '下一页'));
  $('#empty').dataset.copy = page ? 'empty' : 'loading';
  for (const el of document.querySelectorAll('[data-copy]')) el.textContent = t(...labels[el.dataset.copy]);
  if (!page) return;
  renderStudent();
  renderList();
  renderEvent();
}

async function changeRegistration(leave) {
  const path = '/events/' + current.id + '/registrations';
  const result = leave ? await request(path + '/me', 'DELETE') : await request(path, 'POST');
  current = await request('/events/' + current.id);
  renderEvent();
  notice(leave ? t('You left this event.', '已退出活动。')
    : result.status === 'CONFIRMED' ? t('Registration confirmed!', '报名成功！')
    : t('You joined the waitlist.', '已加入候补。'));
}

$('#student').onchange = event => run(async () => {
  await selectStudent(Number(event.target.value));
  if (current) current = await request('/events/' + current.id);
  renderEvent();
});
$('#previous').onclick = () => run(() => browse(page.page - 1));
$('#next').onclick = () => run(() => browse(page.page + 1));
$('#language').onclick = () => { chinese = !chinese; render(); };
$('#browse').onclick = function () {
  this.setAttribute('aria-expanded', String(this.getAttribute('aria-expanded') !== 'true'));
};
$('#retry').onclick = () => run(start);
$('#action').onclick = () => {
  if ($('#action').classList.contains('join')) return run(() => changeRegistration(false));
  const waiting = current.myRegistration.status === 'WAITLISTED';
  $('#question').textContent = waiting ? t('Leave the waitlist?', '退出候补？') : t('Cancel registration?', '取消报名？');
  $('#explanation').textContent = waiting
    ? t('If you rejoin, you’ll go to the back of the line.', '重新加入后，你将排在队尾。')
    : t('You’ll give up your spot at ' + title(current) + '.', '你将放弃「' + title(current) + '」的名额。');
  $('#leave').textContent = $('#action').textContent;
  cancelDialog.returnValue = '';
  cancelDialog.showModal();
};
cancelDialog.onclose = () => {
  if (cancelDialog.returnValue === 'leave') run(() => changeRegistration(true));
};

$('#create').onclick = () => {
  createForm.reset();
  $('#create-error').hidden = true;
  $('#zone').textContent = t('Local time · ', '本地时间 · ') + Intl.DateTimeFormat().resolvedOptions().timeZone;
  createDialog.showModal();
};
$('#dismiss').onclick = () => createDialog.close();
createDialog.oncancel = event => { if (busy) event.preventDefault(); };

// datetime-local supplies a wall-clock value in the browser's time zone.
createForm.onsubmit = event => {
  event.preventDefault();
  const fields = new FormData(createForm);
  const title = fields.get('title').trim();
  const startsAt = new Date(fields.get('startsAt'));
  const registrationDeadline = new Date(fields.get('registrationDeadline'));
  const fail = message => {
    $('#create-error').textContent = message;
    $('#create-error').hidden = false;
  };
  if (!title) return fail(t('Enter an event name.', '请输入活动名称。'));
  if (registrationDeadline > startsAt) {
    return fail(t('Registration must close by the start of the event.', '报名截止时间不能晚于开始时间。'));
  }
  run(async () => {
    $('#create-error').hidden = true;
    $('#publish').disabled = $('#dismiss').disabled = true;
    let created;
    try {
      created = await request('/events', 'POST', {
        title, capacity: Number(fields.get('capacity')),
        location: fields.get('location').trim(), description: fields.get('description').trim(),
        startsAt: startsAt.toISOString(), registrationDeadline: registrationDeadline.toISOString()
      });
    } catch (error) {
      fail(error.message);
      return;
    } finally {
      $('#publish').disabled = $('#dismiss').disabled = false;
    }
    createDialog.close();
    $('#browse').setAttribute('aria-expanded', 'false');
    notice(t('Event created.', '活动已创建。'));
    // The API orders published events by ascending ID. Re-read the page count after inserting.
    const latest = await request('/events?page=0&size=' + pageSize);
    await browse(Math.max(latest.totalPages - 1, 0), created.id);
  });
};

render();
run(start);

// Reflect changes from other sessions without interrupting a student or an open dialog.
setInterval(async () => {
  if (document.hidden || busy || !current || $('dialog[open]') || !$('.error').hidden) return;
  const previous = current;
  try {
    const next = await request('/events/' + current.id);
    if (busy || previous !== current || $('dialog[open]')) return;
    if (next.myRegistration && next.myRegistration.userId !== session.user.id) return;
    if (JSON.stringify(next) === JSON.stringify(previous)) return;
    current = next;
    renderEvent();
  } catch {
    // A transient poll failure should leave the last successful view intact.
  }
}, 15000);
