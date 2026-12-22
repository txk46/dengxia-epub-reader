#!/usr/bin/env python3
"""把中文文案里的半角标点换成全角。用法: python3 -I tools/fullwidth.py 文件...
只处理紧跟在汉字(或中文引号、书名号)后面的标点,以及紧贴汉字的括号;代码里的标点不会紧跟汉字,所以不受影响。"""
import re, sys
MAP = {',': '\uff0c', ':': '\uff1a', ';': '\uff1b', '?': '\uff1f', '!': '\uff01'}
H = '[\u3400-\u9fff\u300b\u300d\u300f\u201d\u2026\uff09]'
def fix(s):
    s = re.sub('(?<=' + H + ')[,:;?!](?![\\w"\']*=>)', lambda m: MAP[m.group()], s)
    # 成对的括号:里面或紧邻处有汉字就整对换掉
    s = re.sub('\\(([^()\\n"\'`$<>={}]*[\u3400-\u9fff][^()\\n"\'`$<>={}]*)\\)', lambda m: '\uff08' + m.group(1) + '\uff09', s)
    return re.sub('(?<=\uff09)[,:;?!]', lambda m: MAP[m.group()], s)
if __name__ == '__main__':
    for p in sys.argv[1:]:
        a = open(p, encoding='utf-8').read(); b = fix(a)
        if a != b: open(p, 'w', encoding='utf-8').write(b); print(p.split('/')[-1], sum(x != y for x, y in zip(a, b)))
