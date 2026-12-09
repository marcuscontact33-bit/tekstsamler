#!/usr/bin/env python3
"""
hjemmeside_til_dokument.py

Gennemgår en hjemmeside, henter al tekst fra hver side og samler den
i ét dokument - én side i dokumentet pr. webside.

Brug:
    python hjemmeside_til_dokument.py https://www.eksempel.dk
    python hjemmeside_til_dokument.py https://www.eksempel.dk -o tekst.docx --max-sider 500
    python hjemmeside_til_dokument.py https://www.eksempel.dk -o tekst.md

Uddataformat vælges ud fra filendelsen: .docx (Word), .md (Markdown) eller .txt.

Kræver:
    pip install requests beautifulsoup4 python-docx
"""

import argparse
import hashlib
import html
import re
import sys
import time
from collections import deque
from datetime import datetime
from urllib.parse import urljoin, urlparse, urlunparse
from urllib.robotparser import RobotFileParser

import requests
from bs4 import BeautifulSoup, Comment, NavigableString, Tag

USER_AGENT = "Mozilla/5.0 (compatible; TekstSamler/1.0)"

# Filtyper der ikke er websider og derfor springes over
SPRING_OVER_ENDELSER = {
    ".pdf", ".jpg", ".jpeg", ".png", ".gif", ".webp", ".svg", ".ico", ".bmp",
    ".zip", ".rar", ".7z", ".gz", ".tar", ".mp3", ".mp4", ".mov", ".avi",
    ".wmv", ".webm", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx",
    ".css", ".js", ".json", ".xml", ".rss", ".woff", ".woff2", ".ttf", ".eot",
    ".exe", ".dmg", ".apk",
}

# Elementer hvis indhold aldrig er læsbar tekst
FJERN_ALTID = {"script", "style", "noscript", "template", "svg", "canvas",
               "iframe", "object", "embed", "head", "meta", "link", "button",
               "select", "input", "textarea", "form"}

# Menuer, sidehoved og sidefod - fjernes medmindre --behold-menuer bruges
MENU_ELEMENTER = {"nav", "header", "footer", "aside"}

# Elementer der starter en ny tekstblok
BLOK_ELEMENTER = {
    "address", "article", "blockquote", "dd", "details", "dialog", "div", "dl",
    "dt", "fieldset", "figcaption", "figure", "h1", "h2", "h3", "h4", "h5", "h6",
    "hgroup", "hr", "li", "main", "ol", "p", "pre", "section", "summary",
    "table", "tbody", "thead", "tfoot", "tr", "ul", "caption",
    "nav", "header", "footer", "aside",
}

UGYLDIGE_TEGN = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")


# --------------------------------------------------------------------------
# URL-håndtering
# --------------------------------------------------------------------------

def normaliser_url(url):
    """Fjerner #anker, ensretter skema/værtsnavn og afsluttende skråstreg."""
    p = urlparse(url)
    sti = p.path or "/"
    if sti != "/" and sti.endswith("/"):
        sti = sti.rstrip("/")
    return urlunparse((p.scheme.lower(), p.netloc.lower(), sti, "", p.query, ""))


def vaertsnavn(url):
    netloc = urlparse(url).netloc.lower()
    return netloc[4:] if netloc.startswith("www.") else netloc


def er_side_paa_sitet(url, domaene, sti_praefiks):
    p = urlparse(url)
    if p.scheme not in ("http", "https"):
        return False
    if vaertsnavn(url) != domaene:
        return False
    if sti_praefiks and not p.path.startswith(sti_praefiks):
        return False
    endelse = "." + p.path.rsplit(".", 1)[-1].lower() if "." in p.path.rsplit("/", 1)[-1] else ""
    return endelse not in SPRING_OVER_ENDELSER


# --------------------------------------------------------------------------
# Tekstudtræk
# --------------------------------------------------------------------------

class TekstUdtraekker:
    """
    Går gennem HTML'en og laver en liste af blokke:
        ("h1".."h6", tekst)  overskrifter
        ("li", tekst)        punkter i lister
        ("pre", tekst)       forformateret tekst (kode o.l.)
        ("p", tekst)         almindelige afsnit
    """

    def __init__(self):
        self.blokke = []
        self.buffer = []
        self.type_stak = ["p"]

    def _skyl(self):
        tekst = "".join(self.buffer)
        self.buffer = []
        aktuel = self.type_stak[-1]
        if aktuel != "pre":
            linjer = [re.sub(r"\s+", " ", l).strip() for l in tekst.split("\n")]
            tekst = "\n".join(l for l in linjer if l)
        else:
            tekst = tekst.strip("\n")
        tekst = tekst.strip(" |").strip()
        if tekst:
            self.blokke.append((aktuel, tekst))

    def _gaa(self, node):
        for barn in node.children:
            if isinstance(barn, Comment):
                continue
            if isinstance(barn, NavigableString):
                self.buffer.append(str(barn))
                continue
            if not isinstance(barn, Tag):
                continue
            navn = barn.name.lower() if barn.name else ""
            if navn == "br":
                self.buffer.append("\n")
            elif navn in ("td", "th"):
                self.buffer.append(" | ")
                self._gaa(barn)
            elif navn == "img":
                pass  # billeder springes over
            elif navn in BLOK_ELEMENTER:
                self._skyl()
                if navn in ("h1", "h2", "h3", "h4", "h5", "h6", "li", "pre"):
                    ny_type = navn
                elif self.type_stak[-1] in ("li", "pre"):
                    ny_type = self.type_stak[-1]  # fx <p> inde i <li>
                else:
                    ny_type = "p"
                self.type_stak.append(ny_type)
                self._gaa(barn)
                self._skyl()
                self.type_stak.pop()
            else:
                self._gaa(barn)  # inline-element (a, span, strong ...)

    def udtraek(self, rod):
        self._gaa(rod)
        self._skyl()
        return self.blokke


def hent_titel(soup, url):
    if soup.title and soup.title.get_text(strip=True):
        return soup.title.get_text(" ", strip=True)
    h1 = soup.find("h1")
    if h1 and h1.get_text(strip=True):
        return h1.get_text(" ", strip=True)
    return urlparse(url).path or url


def find_links(soup, side_url):
    links = []
    base = soup.find("base", href=True)
    base_url = urljoin(side_url, base["href"]) if base else side_url
    for a in soup.find_all("a", href=True):
        href = a["href"].strip()
        if not href or href.startswith(("mailto:", "tel:", "javascript:", "#")):
            continue
        links.append(urljoin(base_url, href))
    return links


def udtraek_side(html_bytes, url, behold_menuer):
    soup = BeautifulSoup(html_bytes, "html.parser")
    titel = hent_titel(soup, url)
    links = find_links(soup, url)  # find links FØR menuer fjernes

    for t in soup.find_all(FJERN_ALTID):
        t.decompose()
    if not behold_menuer:
        for t in soup.find_all(MENU_ELEMENTER):
            t.decompose()
        # Skjulte elementer og typiske cookie-bannere
        for t in soup.select('[hidden], [aria-hidden="true"], [style*="display:none"], '
                             '[style*="display: none"], [id*="cookie" i], [class*="cookie" i]'):
            t.decompose()

    rod = soup.body or soup
    blokke = TekstUdtraekker().udtraek(rod)
    return titel, blokke, links


# --------------------------------------------------------------------------
# Gennemgang af sitet (crawler)
# --------------------------------------------------------------------------

def hent_sitemap_urls(session, start_url, robots_tekst, timeout):
    """Finder side-adresser i sitemap.xml (inkl. sitemap-index), hvis det findes."""
    kandidater = re.findall(r"(?im)^\s*sitemap:\s*(\S+)", robots_tekst or "")
    kandidater.append(urljoin(start_url, "/sitemap.xml"))
    set_sitemaps, urls = set(), []
    koe = deque(kandidater)
    while koe and len(set_sitemaps) < 50:
        sm = koe.popleft()
        if sm in set_sitemaps:
            continue
        set_sitemaps.add(sm)
        try:
            r = session.get(sm, timeout=timeout)
            if r.status_code != 200:
                continue
            xml = r.text
        except Exception:
            continue
        locs = [html.unescape(l.strip()) for l in
                re.findall(r"<loc>\s*(.*?)\s*</loc>", xml, re.I | re.S)]
        if re.search(r"<sitemapindex", xml, re.I):
            koe.extend(locs)
        else:
            urls.extend(locs)
    return urls


def gennemgaa_site(start_url, max_sider, pause, behold_menuer, kun_under_sti,
                   brug_sitemap, ignorer_robots, timeout):
    session = requests.Session()
    session.headers.update({"User-Agent": USER_AGENT,
                            "Accept-Language": "da,en;q=0.8"})

    # Følg evt. viderestilling (fx eksempel.dk -> www.eksempel.dk)
    try:
        r = session.get(start_url, timeout=timeout, allow_redirects=True)
    except requests.RequestException as e:
        if not start_url.startswith("https://"):
            sys.exit(f"Kunne ikke åbne {start_url}: {e}")
        try:  # prøv uden https
            r = session.get("http://" + start_url[8:], timeout=timeout, allow_redirects=True)
        except requests.RequestException:
            sys.exit(f"Kunne ikke åbne {start_url}: {e}")
    start_url = r.url

    domaene = vaertsnavn(start_url)
    sti_praefiks = None
    if kun_under_sti:
        sti = urlparse(start_url).path
        sti_praefiks = sti if sti.endswith("/") else sti.rsplit("/", 1)[0] + "/"

    # robots.txt
    robots = RobotFileParser()
    robots_tekst = ""
    robots_url = urljoin(start_url, "/robots.txt")
    try:
        rr = session.get(robots_url, timeout=timeout)
        if rr.status_code == 200:
            robots_tekst = rr.text
            robots.parse(robots_tekst.splitlines())
        else:
            robots.parse([])
    except requests.RequestException:
        robots.parse([])

    def maa_hentes(url):
        return ignorer_robots or robots.can_fetch(USER_AGENT, url)

    koe = deque([normaliser_url(start_url)])
    set_urls = {normaliser_url(start_url)}

    # Sider fra sitemap.xml hentes til sidst, så rækkefølgen følger sitets
    # egne links, men sider der ikke linkes til, kommer alligevel med.
    sitemap_urls = deque(
        hent_sitemap_urls(session, start_url, robots_tekst, timeout) if brug_sitemap else [])

    sider, set_indhold = [], set()
    while (koe or sitemap_urls) and len(sider) < max_sider:
        if not koe:
            n = normaliser_url(sitemap_urls.popleft())
            if n not in set_urls and er_side_paa_sitet(n, domaene, sti_praefiks):
                set_urls.add(n)
                koe.append(n)
            continue
        url = koe.popleft()
        if not maa_hentes(url):
            print(f"  (robots.txt forbyder) {url}")
            continue
        try:
            r = session.get(url, timeout=timeout, allow_redirects=True)
        except requests.RequestException as e:
            print(f"  FEJL {url}: {e}")
            continue
        time.sleep(pause)

        if r.status_code != 200:
            print(f"  {r.status_code} {url}")
            continue
        if "html" not in r.headers.get("Content-Type", "").lower():
            continue
        endelig_url = normaliser_url(r.url)
        if vaertsnavn(endelig_url) != domaene:
            continue  # viderestillet ud af sitet

        titel, blokke, links = udtraek_side(r.content, endelig_url, behold_menuer)

        for link in links:
            n = normaliser_url(link)
            if n not in set_urls and er_side_paa_sitet(n, domaene, sti_praefiks):
                set_urls.add(n)
                koe.append(n)

        # Spring dubletter over (samme indhold under flere adresser)
        fingeraftryk = hashlib.sha1(
            "\n".join(t for _, t in blokke).encode("utf-8")).hexdigest()
        if fingeraftryk in set_indhold:
            continue
        set_indhold.add(fingeraftryk)

        sider.append({"url": endelig_url, "titel": titel, "blokke": blokke})
        print(f"[{len(sider)}] {titel}  —  {endelig_url}")

    if koe and len(sider) >= max_sider:
        print(f"\nStoppede ved {max_sider} sider (brug --max-sider for flere). "
              f"{len(koe)} adresser blev ikke hentet.")
    return start_url, sider


# --------------------------------------------------------------------------
# Skrivning af dokument
# --------------------------------------------------------------------------

def rens(tekst):
    return UGYLDIGE_TEGN.sub("", tekst)


def skriv_docx(sti, start_url, sider):
    from docx import Document
    from docx.enum.text import WD_BREAK
    from docx.shared import Pt, RGBColor

    doc = Document()
    stil = doc.styles["Normal"]
    stil.font.name = "Calibri"
    stil.font.size = Pt(11)

    # Forside med indholdsfortegnelse
    doc.add_heading(rens(f"Tekst fra {vaertsnavn(start_url)}"), level=0)
    doc.add_paragraph(f"Hentet {datetime.now():%d-%m-%Y %H:%M} fra {start_url}")
    doc.add_paragraph(f"Antal sider: {len(sider)}")
    doc.add_heading("Indhold", level=1)
    for i, side in enumerate(sider, 1):
        doc.add_paragraph(rens(f"{i}. {side['titel']}"))

    for i, side in enumerate(sider, 1):
        doc.add_paragraph().add_run().add_break(WD_BREAK.PAGE)
        doc.add_heading(rens(f"{i}. {side['titel']}"), level=1)
        p = doc.add_paragraph()
        run = p.add_run(side["url"])
        run.italic = True
        run.font.size = Pt(9)
        run.font.color.rgb = RGBColor(0x66, 0x66, 0x66)

        if not side["blokke"]:
            doc.add_paragraph("(Ingen tekst fundet på denne side)")
        for type_, tekst in side["blokke"]:
            tekst = rens(tekst)
            if type_.startswith("h"):
                # Sidens egne overskrifter rykkes ét niveau ned (h1 -> Overskrift 2)
                doc.add_heading(tekst, level=min(int(type_[1]) + 1, 9))
            elif type_ == "li":
                doc.add_paragraph(tekst, style="List Bullet")
            elif type_ == "pre":
                para = doc.add_paragraph()
                r = para.add_run(tekst)
                r.font.name = "Consolas"
                r.font.size = Pt(9)
            else:
                doc.add_paragraph(tekst)
    doc.save(sti)


def skriv_tekst(sti, start_url, sider, markdown):
    ud = []
    if markdown:
        ud.append(f"# Tekst fra {vaertsnavn(start_url)}\n")
        ud.append(f"Hentet {datetime.now():%d-%m-%Y %H:%M} fra {start_url} — {len(sider)} sider\n")
    else:
        ud.append(f"TEKST FRA {vaertsnavn(start_url).upper()}")
        ud.append(f"Hentet {datetime.now():%d-%m-%Y %H:%M} fra {start_url} - {len(sider)} sider\n")

    for i, side in enumerate(sider, 1):
        if markdown:
            ud.append(f"\n---\n\n## {i}. {side['titel']}\n\n*{side['url']}*\n")
        else:
            ud.append("\n" + "=" * 70)
            ud.append(f"SIDE {i}: {side['titel']}")
            ud.append(side["url"])
            ud.append("=" * 70 + "\n")
        for type_, tekst in side["blokke"]:
            if markdown and type_ != "li" and ud and ud[-1].startswith("- "):
                ud.append("")  # blank linje efter en liste
            if type_.startswith("h"):
                if markdown:
                    ud.append("#" * min(int(type_[1]) + 2, 6) + " " + tekst + "\n")
                else:
                    ud.append("\n" + tekst.upper() + "\n")
            elif type_ == "li":
                ud.append(("- " if markdown else "  • ") + tekst)
            elif type_ == "pre" and markdown:
                ud.append("```\n" + tekst + "\n```\n")
            else:
                ud.append(tekst + "\n")
    with open(sti, "w", encoding="utf-8") as f:
        f.write("\n".join(ud))


# --------------------------------------------------------------------------

def main():
    ap = argparse.ArgumentParser(
        description="Henter al tekst fra en hjemmeside og samler den side for side i ét dokument.")
    ap.add_argument("url", help="Hjemmesidens adresse, fx https://www.eksempel.dk")
    ap.add_argument("-o", "--output",
                    help="Uddatafil: .docx, .md eller .txt (standard: <domæne>.docx)")
    ap.add_argument("--max-sider", type=int, default=1000,
                    help="Højeste antal sider der hentes (standard 1000)")
    ap.add_argument("--pause", type=float, default=0.5,
                    help="Sekunder mellem hver forespørgsel (standard 0.5)")
    ap.add_argument("--behold-menuer", action="store_true",
                    help="Medtag menuer, sidehoved og sidefod (fjernes som standard)")
    ap.add_argument("--kun-under-sti", action="store_true",
                    help="Hent kun sider under start-adressens mappe, fx /blog/")
    ap.add_argument("--uden-sitemap", action="store_true",
                    help="Brug ikke sitemap.xml til at finde sider")
    ap.add_argument("--ignorer-robots", action="store_true",
                    help="Ignorér robots.txt (kun på dit eget site)")
    ap.add_argument("--timeout", type=float, default=20, help="Timeout i sekunder")
    args = ap.parse_args()

    url = args.url if "://" in args.url else "https://" + args.url
    print(f"Henter tekst fra {url} ...\n")

    start_url, sider = gennemgaa_site(
        url, args.max_sider, args.pause, args.behold_menuer, args.kun_under_sti,
        not args.uden_sitemap, args.ignorer_robots, args.timeout)

    if not sider:
        sys.exit("Ingen sider med tekst blev fundet.")

    output = args.output or (vaertsnavn(start_url).replace(":", "_") + ".docx")
    endelse = output.rsplit(".", 1)[-1].lower() if "." in output else "docx"
    if endelse == "docx":
        skriv_docx(output, start_url, sider)
    elif endelse in ("md", "markdown"):
        skriv_tekst(output, start_url, sider, markdown=True)
    else:
        skriv_tekst(output, start_url, sider, markdown=False)

    print(f"\nFærdig! {len(sider)} sider gemt i {output}")


if __name__ == "__main__":
    main()
