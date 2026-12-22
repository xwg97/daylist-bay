"""Offline recognition of a single unambiguous Chinese date/time in a task."""
import re
from dataclasses import dataclass
from datetime import datetime,date,time,timedelta
from calendar import monthrange

@dataclass
class Match:
    due:object
    title:str
    label:str
    manual:bool=False

CN='零〇一二两三四五六七八九十'
N=r'(?:\d{1,2}|[零〇一二两三四五六七八九十]{1,3})'
Y=r'(?:[12]\d{3}|[一二][零〇一二三四五六七八九]{3})'
def num(x):
    if x.isdigit():return int(x)
    if '十' in x:
        a,b=x.split('十',1);return (num(a) if a else 1)*10+(num(b) if b else 0)
    return int(''.join(str('零一二三四五六七八九'.index(i)) for i in x.replace('两','二').replace('〇','零')))
def md(y,m,d,ref):
    if y:return date(y,m,d)
    for year in range(ref.year,ref.year+9):
        if 1<=m<=12 and 1<=d<=monthrange(year,m)[1]:
            val=date(year,m,d)
            if val>=ref:return val
    raise ValueError()
def month_day(ref,delta,day):
    y,m=divmod(ref.year*12+ref.month-1+delta,12)
    return date(y,m+1,day)
period=r'(?:凌晨|清晨|早上|早晨|上午|中午|下午|傍晚|晚上|今晚|明晚|今早|明早)'
date_re=re.compile(rf"""
(?P<relative>大后天|后天|明天|今天|今日|明日|后日)|
(?P<week>(?:下下|下个|本|这|下)?(?:周|星期|礼拜)[一二三四五六日天1-7])|
(?P<full>(?<!\d){Y}\s*[-./]\s*\d{{1,2}}\s*[-./]\s*\d{{1,2}}(?!\d)(?:日|号)?)|
(?P<ymd>(?<![\d零〇一二三四五六七八九十])(?:(?:{Y}|今年|明年|后年)\s*年?\s*)?{N}\s*月\s*{N}\s*(?:号|日|(?![\d点时:分])))|
(?P<near>(?:本月|这个月|下个月|下月)\s*{N}\s*[号日])|
(?P<short>(?<![\d./:-])\d{{1,2}}[-/]\d{{1,2}}(?![\d./:-]))|
(?P<onlyday>(?<![\d月./-]){N}\s*[号日](?!期|报|常|志|本|历|程|记|益|间|均|线|码))|
(?P<month>(?<!\d)(?:(?:{Y}年|今年|明年|后年)\s*)?{N}月(?!份|报|均|度|刊|亮))
""",re.X)
clock_re=re.compile(rf'(?<!\d)(?:(?P<period>{period})\s*)?(?P<h>{N})(?:\s*:\s*(?P<colon>\d{{1,2}})(?::\d{{2}})?(?!\d)|\s*[点时](?!间|候|差|数|位|线|评|击|钟方向|段|水|采样|要求|建议|问题)(?:钟|整|\s*(?P<m>半|一刻|三刻|{N})分?)?)(?!\d)')
delay_re=re.compile(r'(?<!\d)(\d{1,4})\s*(分钟|小时|天)后')
trans=str.maketrans('０１２３４５６７８９：／－．','0123456789:/-.')
def recognize(raw,now=None,default=None,keep=True):
    if not raw.strip():return None
    now=now or datetime.now()
    today=now.date();s=raw.translate(trans)
    # Exclude URLs and file names from date candidates. Preserve original indices.
    s=re.sub(r'https?://\S+|[a-zA-Z]:[\\/][^\s]+',lambda x:' '*len(x[0]),s)
    s=re.sub(r'[（(]\s*(?:星期|周|礼拜)[一二三四五六日天]\s*[）)]',lambda m:' '*len(m[0]),s)
    s=re.sub(r'(?<!\d)\d{1,2}-\d{1,2}\s*(?=mg|kg|km|cm|mm|mL|%|页|岁|人|次|个|天|分钟|小时)',lambda m:' '*len(m[0]),s,flags=re.I)
    dates=list(date_re.finditer(s))
    # A month in a topic such as "开展12月线上党课" is weaker than an explicit day.
    if any(m.lastgroup!='month' for m in dates) or re.search(r'(?:明晚|明早|今晚|今早)\s*'+N+r'\s*[:点时]',s):
        dates=[m for m in dates if m.lastgroup!='month' or '年' in m[0]]
    delay=delay_re.search(s)
    def warning(label):return Match(None,raw.strip(),label,True)
    try:
        spans=[];day=None;hour=minute=None;monthly=False
        if len(dates)>1:return warning('发现多个日期，请选择')
        if dates:
            a=dates[0];key=a.lastgroup;part=re.sub(r'\s+','',a[0]);spans.append(a.span())
            if key=='relative':
                day=today+timedelta(days={'今天':0,'今日':0,'明日':1,'明天':1,'后天':2,'后日':2,'大后天':3}[part])
            elif key=='week':
                wd=int(part[-1])-1 if part[-1].isdigit() else '一二三四五六日'.index(part[-1].replace('天','日'))
                delta=wd-today.weekday()
                if part.startswith('下下'):delta+=14
                elif part.startswith('下'):delta+=7
                elif not part.startswith(('本','这')):delta%=7
                day=today+timedelta(days=delta)
            elif key in ('full','short','ymd','month'):
                vals=[num(v) for v in re.findall(r'\d+|['+CN+']+',part)]
                year=None
                if part.startswith(('明年','今年','后年')):year=today.year+{'今':0,'明':1,'后':2}[part[0]]
                if vals[0]>99:year=vals.pop(0)
                if key=='month':
                    monthly=True;vals.append(1)
                if len(vals)!=2:raise ValueError()
                if monthly and not year and vals[0]==today.month:year=today.year
                day=md(year,*vals,today)
            elif key=='near':day=month_day(today,int(part.startswith('下')),num(re.search(N,part)[0]))
            else:
                n=num(part[:-1])
                if not 1<=n<=31:raise ValueError()
                for i in range(13):
                    try:day=month_day(today,i,n)
                    except ValueError:continue
                    if day>=today:break
        rest=list(s)
        for start,end in spans:rest[start:end]=' '*(end-start)
        rest=''.join(rest)
        clocks=list(clock_re.finditer(rest))
        if len(clocks)==2 and re.fullmatch(r'\s*(?:[-—–―~～－]+|至|到)\s*',rest[clocks[0].end():clocks[1].start()]):
            stop=clocks.pop()
            if num(stop['h'])>23 or (stop['colon'] and int(stop['colon'])>=60):
                return warning('结束时间无效，请修改')
            spans.append((clocks[0].end(),stop.end()))
        if len(clocks)>1 or len(delay_re.findall(s))>1 or (delay and (clocks or dates)):return warning('有多个时间，请选择')
        if delay:
            n=int(delay[1]);due=(now+timedelta(minutes=n*{'分钟':1,'小时':60,'天':1440}[delay[2]])).replace(second=0,microsecond=0)
            spans.append(delay.span())
        else:
            if clocks:
                t=clocks[0];h=num(t['h']);m=t['colon'] or t['m'] or '0';p=t['period'] or ''
                minute={'半':30,'一刻':15,'三刻':45}.get(m)
                if minute is None:minute=num(m)
                if p in ['下午','晚上','傍晚','今晚','明晚'] and 1<=h<12:h+=12
                elif p=='中午' and 1<=h<=5:h+=12
                elif p in ('凌晨','上午','早上') and h==12:h=0
                if p.startswith(('今','明')) and day is None:day=today+timedelta(days=int(p[0]=='明'))
                hour=h
                start=t.start()
                while start<t.end() and rest[start].isspace():start+=1
                spans.append((start,t.end()))
            elif not day:
                if re.search(r'(?<!\d)(?:19|20|21)\d{2}年(?!度|代)',s):
                    y=int(re.search(r'(?<!\d)((?:19|20|21)\d{2})年',s)[1])
                    return Match(date(y,1,1),raw.strip(),f'{y} 年 · 请选择月日',True)
                return None
            if monthly:return Match(day,raw.strip(),day.strftime('%Y 年 %m 月 · 请选择日期'),True)
            if hour is None and default is None:due=day
            else:
                due=datetime.combine(day or today,time(hour if hour is not None else default,minute or 0))
                if day is None and due<=now:due+=timedelta(days=1)
        clean=raw
        for start,end in sorted(spans,reverse=True):clean=clean[:start]+' '+clean[end:]
        clean=re.sub(r'\s+',' ',clean).strip(' ，,。:：-—、\t\r\n')
        title=raw.strip() if keep or not clean else clean
        if type(due)==date:
            return Match(due,title,due.strftime('%Y-%m-%d  仅日期 · 不提醒'),False)
        past=due<=now
        label=due.strftime('%Y-%m-%d  %H:%M')
        return Match(due,title,label+('  已过，请修改' if past else ''),past)
    except (ValueError,IndexError,OverflowError,TypeError):return warning('日期或时间无效，请修改')


_PREFIX_RE = re.compile(r'^(?:【[^】]{1,12}】|\[[^\]]{1,12}\]|(?:通知|提醒|公告|转发|待办)\s*[：:]|@所有人\s*)\s*')
_TITLE_LABEL_RE = re.compile(r'^(?:主题|标题|事项|会议|议题|活动)\s*[：:]\s*(.+)$')
_DATE_LABEL_RE = re.compile(r'^(?:时间|会议时间|开始时间|截止(?:时间)?|日期)\s*[：:]')
_SALUTATION_RE = re.compile(
    r'^(?:@所有人|各位[\u4e00-\u9fa5]{0,4}|大家好|同学们|老师们|同事们|请查收|转发|通知|公告|紧急通知|会议通知|活动通知|温馨提示)[：:，,！!。\s]*$'
)
_CHECKLIST_RE = re.compile(r'^(\s*)(?:([-*])\s*\[([ xX])\]|([☐☑✓✔]))\s+(.*)$')


def _strip_prefixes(line: str) -> str:
    cur = line.strip()
    while True:
        nxt = _PREFIX_RE.sub('', cur).strip()
        if nxt == cur:
            return cur
        cur = nxt


def parse_shared_text(raw: str, now=None):
    """Extract (title, body, due, hint_label) from pasted or shared multi-line notice text."""
    text = (raw or '').replace('\r\n', '\n').replace('\r', '\n').strip()
    if not text:
        return '', '', None, ''
    lines = [ln.strip() for ln in text.split('\n') if ln.strip()]
    first_line = lines[0] if lines else text

    # Prefer unambiguous match across full text; if multiple dates exist, prefer explicit date-labeled lines first
    match = recognize(text, now=now, keep=False)
    if match is None or match.manual:
        for ln in lines:
            if _DATE_LABEL_RE.match(ln):
                cand = recognize(ln, now=now, keep=False)
                if cand is not None and not cand.manual:
                    match = cand
                    break
    if match is None or match.manual:
        for ln in lines:
            cand = recognize(ln, now=now, keep=False)
            if cand is not None and not cand.manual:
                match = cand
                break

    due = match.due if (match and not match.manual) else None
    hint = match.label if match else ''

    # Smarter title selection: explicit labeled title line, else skip pure salutations/headers
    base_title = ''
    for ln in lines:
        cleaned_ln = _strip_prefixes(ln)
        tm = _TITLE_LABEL_RE.match(cleaned_ln)
        if tm and len(tm.group(1).strip()) >= 2:
            base_title = tm.group(1).strip()
            break
    if not base_title:
        for ln in lines:
            cleaned_ln = _strip_prefixes(ln)
            if not cleaned_ln or _SALUTATION_RE.match(cleaned_ln):
                continue
            base_title = cleaned_ln
            break
    if not base_title:
        base_title = _strip_prefixes(first_line) or first_line

    line_match = recognize(base_title, now=now, keep=False)
    if line_match and not line_match.manual and line_match.title and len(line_match.title) >= 2:
        clean_title = line_match.title
    else:
        clean_title = base_title

    if len(clean_title) > 48:
        clean_title = clean_title[:48].rstrip(' ，,。:：;；') + '…'

    # Keep complete original text in body if multi-line or truncated so no notice detail is lost
    body = text if (len(lines) > 1 or len(text) > len(clean_title) + 6) else ''
    return clean_title, body, due, hint


def parse_checklist(body: str) -> list[tuple[int, bool, str]]:
    """Return list of (line_idx, checked, label) for checklist lines in plain-text body."""
    items: list[tuple[int, bool, str]] = []
    for idx, line in enumerate((body or '').splitlines()):
        m = _CHECKLIST_RE.match(line)
        if not m:
            continue
        if m.group(2):
            checked = m.group(3).lower() == 'x'
        else:
            checked = m.group(4) in ('☑', '✓', '✔')
        items.append((idx, checked, m.group(5).strip()))
    return items


def toggle_checklist_line(body: str, line_index: int) -> str:
    """Toggle a checklist line in-place while preserving exact bullet syntax."""
    lines = (body or '').splitlines()
    if not (0 <= line_index < len(lines)):
        return body
    m = _CHECKLIST_RE.match(lines[line_index])
    if not m:
        return body
    indent = m.group(1)
    text = m.group(5)
    if m.group(2):
        bullet = m.group(2)
        new_mark = ' ' if m.group(3).lower() == 'x' else 'x'
        lines[line_index] = f'{indent}{bullet} [{new_mark}] {text}'
    else:
        new_sym = '☐' if m.group(4) in ('☑', '✓', '✔') else '☑'
        lines[line_index] = f'{indent}{new_sym} {text}'
    return '\n'.join(lines)


def append_checklist_item(body: str, item_text: str) -> str:
    """Append a '- [ ] <item>' line cleanly to body."""
    cleaned = (item_text or '').strip()
    if not cleaned:
        return body
    prefix = f'- [ ] {cleaned}'
    cur = (body or '').rstrip('\n')
    return f'{cur}\n{prefix}' if cur else prefix

