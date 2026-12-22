#!/usr/bin/env python3
"""生成几本小样书,覆盖容易出错的情况。用法:python3 -I make_samples.py <输出目录>"""
import os, struct, sys, zipfile, zlib

def png(w, h, f):
    raw = b''.join(b'\0' + b''.join(bytes(f(x, y)) for x in range(w)) for y in range(h))
    c = lambda t, d: struct.pack('>I', len(d)) + t + d + struct.pack('>I', zlib.crc32(t + d) & 0xffffffff)
    return b'\x89PNG\r\n\x1a\n' + c(b'IHDR', struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)) + c(b'IDAT', zlib.compress(raw, 6)) + c(b'IEND', b'')

cover = png(600, 800, lambda x, y: (30, 42, 56) if not (60 < x < 540 and 330 < y < 340) else (214, 170, 92))
photo = png(640, 400, lambda x, y: (int(90 + x / 5), int(120 + y / 4), 170))
gaiji = png(48, 48, lambda x, y: (0, 0, 0) if (x // 6 + y // 6) % 2 == 0 else (255, 255, 255))

def book(path, title, author, chapters, css='', images=None, cover_mode='svg', toc=True, broken=False, fixed=False):
    images = dict(images or {})
    images['cover.png'] = cover
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr(zipfile.ZipInfo('mimetype'), 'application/epub+zip')
        z.writestr('META-INF/container.xml', '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        names = ['cover.xhtml'] + ['c%03d.xhtml' % i for i in range(1, len(chapters) + 1)]
        man = ''.join('<item id="i%d" href="%s" media-type="application/xhtml+xml"/>' % (i, n) for i, n in enumerate(names))
        man += ''.join('<item id="img%d" href="%s" media-type="image/png"%s/>' % (i, n, ' properties="cover-image"' if n == 'cover.png' and cover_mode == 'prop' else '') for i, n in enumerate(images))
        man += '<item id="css" href="style.css" media-type="text/css"/><item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>'
        z.writestr('OEBPS/content.opf', '<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">dengxia-%s</dc:identifier><dc:title>%s</dc:title><dc:creator>%s</dc:creator><dc:language>zh-CN</dc:language>%s</metadata><manifest>%s</manifest><spine toc="ncx">%s</spine></package>' % (title, title, author, '<meta property="rendition:layout">pre-paginated</meta>' if fixed else '', man, ''.join('<itemref idref="i%d"/>' % i for i in range(len(names)))))
        z.writestr('OEBPS/style.css', css)
        if toc:
            z.writestr('OEBPS/toc.ncx', '<?xml version="1.0"?><ncx><navMap>%s</navMap></ncx>' % ''.join('<navPoint><navLabel><text>%s</text></navLabel><content src="%s"/></navPoint>' % (t, names[i + 1]) for i, (t, _) in enumerate(chapters)))
        z.writestr('OEBPS/cover.xhtml', '<html><body><svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 600 800"><image width="600" height="800" xlink:href="cover.png"/></svg></body></html>')
        for i, (t, b) in enumerate(chapters):
            h = b if broken else '<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>%s</title><link rel="stylesheet" href="style.css"/></head><body>%s</body></html>' % (t, b)
            z.writestr('OEBPS/' + names[i + 1], h if isinstance(h, bytes) else h.encode('utf-8'))
        for n, d in images.items(): z.writestr('OEBPS/' + n, d)

def main(out):
    os.makedirs(out, exist_ok=True)
    P = '春江潮水连海平,海上明月共潮生。滟滟随波千万里,何处春江无月明!'.replace(',', ',').replace('!', '!')
    rich = [
        ('表格', '<h1>第一章 表格</h1><p>下面是一张带边框的表:</p><table border="1"><thead><tr><th>朝代</th><th>诗人</th><th>代表作</th></tr></thead><tbody>' + ''.join('<tr><td>%s</td><td>%s</td><td>%s</td></tr>' % r for r in [('唐', '李白', '《将进酒》《静夜思》《早发白帝城》'), ('唐', '杜甫', '《春望》《登高》'), ('宋', '苏轼', '《水调歌头》《念奴娇·赤壁怀古》'), ('宋', '李清照', '《如梦令》'), ('元', '马致远', '《天净沙·秋思》')]) + '</tbody></table><p>表格之后的正文。' + P * 6 + '</p>'),
        ('注释', '<h1>第二章 注释</h1><p>正文里有三种注释:标准脚注<a epub:type="noteref" href="#fn1">1</a>,上标链接<sup><a href="c003.xhtml#n2" id="b2">[2]</a></sup>,以及隐藏脚注<a epub:type="noteref" href="#fn3">③</a>。' + P * 8 + '</p><p>第二段又有一处<sup><a href="c003.xhtml#n4" id="b4">[4]</a></sup>。' + P * 5 + '</p><aside epub:type="footnote" id="fn1"><p>这是标准脚注的内容。</p></aside><aside epub:type="footnote" id="fn3" hidden="hidden"><p>平时隐藏、只在弹窗里出现的脚注。它比较长,用来检查弹窗换行:' + P * 3 + '</p></aside>'),
        ('注释列表', '<h1>注释</h1><p id="n2"><a href="c002.xhtml#b2">[2]</a> 放在书末的注释,点标号可以返回。</p><p id="n4"><a href="c002.xhtml#b4">[4]</a> 另一条书末注释。</p>'),
        ('图片与引用', '<h1>第四章 图片与引用</h1><p>文中夹一个生僻字图片<img src="gaiji.png" alt="字"/>,高度应与文字一致。</p><div><img src="photo.png" alt="风景"/></div><p class="cap">图 4-1 一张示意图</p><blockquote><p>引用的文字左右都要缩进。' + P * 3 + '</p></blockquote><ul><li>第一项</li><li>第二项,文字比较长,需要折行的时候应当与第一行文字对齐,而不是与圆点对齐。<ol><li>嵌套甲</li><li>嵌套乙</li></ol></li></ul><hr/><pre>def hello():\n    print("你好")</pre><p>注音:<ruby>灯<rt>dēng</rt>下<rt>xià</rt></ruby>读书。H<sub>2</sub>O 与 x<sup>2</sup>。</p>'),
        ('中英混排', '<h1>第五章 中英混排</h1>' + '<p>在2024年,GPT-4、Claude等大模型的上下文长度已经超过100K token;“引号”与‘单引号’——破折号……省略号,都要排得规矩。</p>' * 6 + '<p lang="en">' + 'It was the best of times, it was the worst of times, it was the age of wisdom, it was the age of foolishness, it was the epoch of belief, it was the epoch of incredulity, it was the season of Light, it was the season of Darkness. ' * 5 + '</p>'),
    ]
    book(os.path.join(out, '样书·版式大全.epub'), '版式大全', '样书', rich, '.cap{text-align:center;font-size:.85em;color:#666} blockquote{margin:1em 2em}', {'photo.png': photo, 'gaiji.png': gaiji})
    long = '<h1>一章到底</h1>' + ''.join('<p>第%d段。%s</p>' % (i, P * 5) for i in range(1, 9001))
    book(os.path.join(out, '样书·超长章节.epub'), '超长章节', '样书', [('一章到底', long)])
    bad = [('坏标签', '<html><body><h2>没有闭合的标签<p>第一段<b>加粗<p>第二段<i>斜体</b>错位</i><table><tr><td>只有开头<p>表后文字&nbsp;&unknown; < 5 & 6 > 3'), ('国标编码', '<?xml version="1.0" encoding="gb2312"?><html><body><h2>国标编码</h2><p>这一章用 GB2312 编码保存,应当正常显示。</p></body></html>'.encode('gb18030'))]
    book(os.path.join(out, '样书·残缺标签.epub'), '残缺标签', '样书', bad, broken=True, toc=False)
    book(os.path.join(out, '样书·固定版式.epub'), '固定版式', '样书', [('第%d页' % i, '<div style="position:absolute"><img src="photo.png"/></div>') for i in range(1, 6)], images={'photo.png': photo}, fixed=True, cover_mode='prop')

if __name__ == '__main__': main(sys.argv[1])
