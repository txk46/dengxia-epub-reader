#!/usr/bin/env python3
"""生成内置的使用指南 EPUB。用法： python3 -I tools/make_guide.py app/src/main/assets/guide.epub"""
import sys, zipfile

def page(title, body):
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!DOCTYPE html>
<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="zh-CN"><head><title>{title}</title><link rel="stylesheet" href="style.css"/></head><body>
<h1>{title}</h1>
{body}
</body></html>'''

CH = []
CH.append(("遥控器怎么用", '''
<p>欢迎使用灯下。现在你看到的就是一本书，可以边看边试。</p>
<table>
<tr><th>按键</th><th>作用</th></tr>
<tr><td>右键、下键</td><td>下一页</td></tr>
<tr><td>左键、上键</td><td>上一页</td></tr>
<tr><td>按住左右键</td><td>连续快翻，松手停下</td></tr>
<tr><td>确定键</td><td>打开菜单</td></tr>
<tr><td>长按确定键</td><td>选句划线</td></tr>
<tr><td>菜单键</td><td>调字号、字体、行距</td></tr>
<tr><td>返回键</td><td>关闭菜单，或回到书架</td></tr>
</table>
<p>读到哪里会自动记住，随时可以按返回键离开，下次打开还在原来的位置。</p>
<p>如果你的遥控器没有菜单键，按确定键，再选「版式」，效果一样。</p>
<p>上下键也可以改成跳章节或调字号，音量键可以改成翻页：按确定键，选「更多」。</p>
'''))
CH.append(("试读：桃花源记", '''
<p class="by">陶渊明</p>
<p>晋太元中，武陵人捕鱼为业。缘溪行，忘路之远近。忽逢桃花林，夹岸数百步，中无杂树，芳草鲜美，落英缤纷<a epub:type="noteref" href="notes.xhtml#n1">①</a>。渔人甚异之，复前行，欲穷其林。</p>
<p>林尽水源，便得一山，山有小口，仿佛若有光。便舍船，从口入。初极狭，才通人。复行数十步，豁然开朗。土地平旷，屋舍俨然，有良田、美池、桑竹之属。阡陌交通，鸡犬相闻。其中往来种作，男女衣着，悉如外人。黄发垂髫<a epub:type="noteref" href="notes.xhtml#n2">②</a>,并怡然自乐。</p>
<p>见渔人，乃大惊，问所从来。具答之。便要还家<a epub:type="noteref" href="notes.xhtml#n3">③</a>,设酒杀鸡作食。村中闻有此人，咸来问讯。自云先世避秦时乱，率妻子邑人来此绝境，不复出焉，遂与外人间隔。问今是何世，乃不知有汉，无论魏晋。此人一一为具言所闻，皆叹惋。余人各复延至其家，皆出酒食。停数日，辞去。此中人语云：“不足为外人道也。”</p>
<p>既出，得其船，便扶向路，处处志之。及郡下，诣太守，说如此。太守即遣人随其往，寻向所志，遂迷，不复得路。</p>
<p>南阳刘子骥，高尚士也，闻之，欣然规往。未果，寻病终。后遂无问津者。</p>
<h2>五柳先生传</h2>
<p class="by">陶渊明</p>
<p>先生不知何许人也，亦不详其姓字。宅边有五柳树，因以为号焉。闲静少言，不慕荣利。好读书，不求甚解；每有会意，便欣然忘食。性嗜酒，家贫不能常得。亲旧知其如此，或置酒而招之。造饮辄尽，期在必醉；既醉而退，曾不吝情去留。环堵萧然，不蔽风日；短褐穿结，箪瓢屡空，晏如也。常著文章自娱，颇示己志。忘怀得失，以此自终。</p>
<p>赞曰：黔娄之妻有言：“不戚戚于贫贱，不汲汲于富贵。”其言兹若人之俦乎？衔觞赋诗，以乐其志。无怀氏之民欤？葛天氏之民欤？</p>
<p class="tip">这一篇里有三处注释。按确定键，光标会直接停在「注释」上，再按一次就能看到。</p>
'''))
CH.append(("把书传进来", '''
<h2>用手机或电脑</h2>
<p>在书架右上角选「传书」，用手机扫屏幕上的二维码，或者在电脑浏览器里输入屏幕上的网址。手机、电脑要和投影仪连着同一个无线网。</p>
<p>网页上可以一次选很多本，也可以把书直接拖进去。从苹果图书里拷出来的 EPUB 其实是文件夹，拖进网页会自动打包。</p>
<p>传书的时候，投影仪要停在传书页。离开那一页，传书服务就会关掉。</p>
<h2>用 U 盘</h2>
<p>把 EPUB 拷到 U 盘，插到投影仪上，在书架右上角选「设置」，再选「从 U 盘导入」。书会复制到投影仪里，导入后可以拔掉 U 盘。</p>
<h2>支持什么格式</h2>
<p>只支持 EPUB。带 DRM 加密的书打不开。竖排的书会按横排显示。</p>
'''))
CH.append(("调成喜欢的样子", '''
<p>看书时按菜单键，右边会打开「版式」面板。每改一项，左边的正文马上跟着变。</p>
<p><b>字号</b>有二十档。投影距离远、屏幕小，就选大一点。</p>
<p><b>字体</b>内置思源黑体、思源宋体和霞鹜文楷。想用别的字体，可以在传书网页上传。</p>
<p><b>书籍样式</b>默认是「统一排版」，不管书原来怎么排，看起来都一样清爽。想看原书的设计，改成「保留原书」。</p>
<p><b>配色</b>在菜单里单独一项，有六套，书架和菜单会一起变。觉得投影太亮，可以在「配色」里调暗，或者加一点暖色。也可以让它按时间自动切换日夜配色。</p>
'''))
CH.append(("找内容、做笔记", '''
<h2>目录和进度</h2>
<p>按确定键打开菜单。「目录」里按左右键能跳到上一篇、下一篇。「进度」可以拖到书里任何位置。</p>
<p>每次跳转以后，菜单里会多出一项「回到原处」，点它就能回去。</p>
<h2>搜索</h2>
<p>搜索用拼音首字母。想找「桃花源」，输入 thy 就行。同一串字母对上好几个词时，先在上面一排挑词，再往下选具体位置。键盘右下角的「输入法」可以调出系统输入法。</p>
<h2>划线和批注</h2>
<p>长按确定键，正文里会选中一句话。左右键换一句，下键多选一句，上键少选一句，确定键划线或写批注。</p>
<p>所有划线都在菜单的「笔记」里，也能在传书网页上一次导出。</p>
<h2>书签</h2>
<p>菜单里选「书签」，第一行就是「在本页加书签」。</p>
'''))
CH.append(("自动翻页和定时休息", '''
<p>菜单里选「自动翻页」，会按每一页的字数决定停多久，屏幕最下面有一条细线显示剩余时间。确定键暂停或继续，上下键调快慢，返回键结束。</p>
<p>「更多」里有「定时休息」，最长九十分钟。时间到了画面会变黑，进度已经存好，按任意键可以继续读。</p>
<p>「更多」里还有「阅读统计」，能看到今天、本周读了多久。</p>
'''))
CH.append(("备份和常见问题", '''
<h2>换机器或重装前</h2>
<p>打开「传书」，在网页最下面选「下载备份」。新机器上先恢复备份，再把书传上去，进度、书签和划线会自动接上。</p>
<h2>手机打不开传书网址</h2>
<p>先看手机和投影仪是不是同一个无线网。有的路由器开了「访客网络」或「设备隔离」，两台设备互相看不见，需要在路由器里关掉。</p>
<h2>书里有的图片不显示</h2>
<p>少数书用了特殊的图片格式，会显示成灰色方块，不影响读正文。</p>
<h2>出了问题</h2>
<p>传书网页最下面可以下载「诊断日志」。里面只有运行记录，没有书的内容。</p>
'''))
NOTES = '''<aside epub:type="footnote" id="n1"><p>落英缤纷：落花纷纷的样子。落英，落花；一说初开的花。</p></aside>
<aside epub:type="footnote" id="n2"><p>黄发垂髫：老人和小孩。黄发指老年人，旧说是长寿的特征；垂髫指小孩垂下来的头发。</p></aside>
<aside epub:type="footnote" id="n3"><p>要：通「邀」，邀请。</p></aside>'''
CSS = '''h1{font-size:1.5em;text-align:left;margin:0 0 1em}h2{font-size:1.15em;margin:1.4em 0 .6em}p{text-indent:2em;margin:0 0 .4em}.by{text-indent:0;color:#777;margin-bottom:1em}.tip{text-indent:0;margin-top:1.5em;color:#777}table{width:100%;border-collapse:collapse}td,th{border-bottom:1px solid #ccc;text-align:left;padding:.4em .6em}'''

# 半角标点在源码里好写，出书时换成全角
def full(s):
    out=[]; tag=False
    for i,c in enumerate(s):
        if c=='<': tag=True
        if not tag and c in ',:;?!' and i>0 and ord(s[i-1])>0x2E80 or not tag and c in ',:;?!' and i>0 and s[i-1] in '>”」' : c={',':'\uff0c',':':'\uff1a',';':'\uff1b','?':'\uff1f','!':'\uff01'}[c]
        if c=='>': tag=False
        out.append(c)
    return ''.join(out)

def main(dst):
    with zipfile.ZipFile(dst,'w') as z:
        def put(n,s,st=zipfile.ZIP_DEFLATED):
            i=zipfile.ZipInfo(n,(2026,1,1,0,0,0)); i.compress_type=st; z.writestr(i,s)
        put('mimetype','application/epub+zip',zipfile.ZIP_STORED)
        put('META-INF/container.xml','<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        items=''.join(f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>' for i in range(len(CH)))
        refs=''.join(f'<itemref idref="c{i}"/>' for i in range(len(CH)))
        put('OEBPS/content.opf',f'''<?xml version="1.0" encoding="utf-8"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">app.dengxia.guide</dc:identifier><dc:title>灯下使用指南</dc:title><dc:creator>灯下</dc:creator><dc:language>zh-CN</dc:language><dc:description>遥控器按键、传书、调版式、搜索和划线，十分钟看完。</dc:description><meta property="dcterms:modified">2026-01-01T00:00:00Z</meta></metadata><manifest><item id="nav" href="nav.xhtml" properties="nav" media-type="application/xhtml+xml"/><item id="css" href="style.css" media-type="text/css"/>{items}<item id="notes" href="notes.xhtml" media-type="application/xhtml+xml"/></manifest><spine>{refs}<itemref idref="notes" linear="no"/></spine></package>''')
        put('OEBPS/nav.xhtml','<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><head><title>目录</title></head><body><nav epub:type="toc"><ol>'+''.join(f'<li><a href="c{i}.xhtml">{full(t)}</a></li>' for i,(t,_) in enumerate(CH))+'</ol></nav></body></html>')
        put('OEBPS/style.css',CSS)
        for i,(t,b) in enumerate(CH): put(f'OEBPS/c{i}.xhtml',page(full(t),full(b)))
        put('OEBPS/notes.xhtml',page('注释',full(NOTES)))
main(sys.argv[1])
