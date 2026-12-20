package app.wordlens.reader;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import app.wordlens.reader.OcrSegmenter.Box;

final class SegmentationCases {
    private static final class Case {
        final String name;
        final List<Box> boxes;
        final int click, paragraphCount, selectedIndex;
        final int[] selectedLines;

        Case(String name, int click, int paragraphCount, int selectedIndex, Box[] boxes, int... selectedLines) {
            this.name = name;
            this.boxes = Arrays.asList(boxes);
            this.click = click;
            this.paragraphCount = paragraphCount;
            this.selectedIndex = selectedIndex;
            this.selectedLines = selectedLines;
        }
    }

    private static final Case[] CASES = {
        new Case("紧邻短帖", 1, 2, 1, new Box[] {
                line("Just put out the new build", 0, 250, 0),
                line("Here is another update", 26, 239, 1)
        }, 1),
        new Case("短帖紧跟指标行", 0, 2, 0, new Box[] {
                line("Just put out the new build", 0, 250, 0),
                line("3 replies 18 likes", 26, 200, 1)
        }, 0),
        new Case("宽行距长段邻接密集小字", 3, 2, 0, longParagraph(), range(0, 16)),
        new Case("句号碰上自然换行", 2, 1, 0, new Box[] {
                line("The first line spans nearly the entire available width", 0, 330, 0),
                line("and carries on here.", 26, 143, 0),
                line("The next sentence begins on an ordinary wrapped line.", 52, 336, 0)
        }, 0, 1, 2),
        new Case("段末短行", 2, 1, 0, new Box[] {
                line("It was a very long journey from the station into town", 0, 330, 0),
                line("and finally home.", 26, 129, 0),
                line("At last!", 52, 69, 0)
        }, 0, 1, 2),
        new Case("列表和自然折行", 2, 1, 0, new Box[] {
                line("1. Read the passage and consider", 0, 246, 0),
                box("the examples first", 29, 26, 189, 46, 0),
                line("2. Write a brief answer", 52, 233, 0),
                box("in your own words", 29, 78, 176, 98, 0)
        }, 0, 1, 2, 3),
        new Case("缩进引用", 2, 2, 1, new Box[] {
                box("The quotation extends to the next", 20, 0, 275, 20, 0),
                box("line and finishes here", 20, 26, 255, 46, 0),
                line("The article resumes below the quotation", 52, 290, 1)
        }, 2),
        new Case("中英混排", 2, 1, 0, new Box[] {
                line("这里是比较长的开头，延伸到接近屏幕边缘", 0, 327, 0),
                line("这是补充说明。", 26, 133, 0),
                line("The English version follows on the next line.", 52, 310, 0)
        }, 0, 1, 2),
        new Case("内联粗体拆块", 1, 1, 0, new Box[] {
                box("Release notes", 12, 12, 112, 28, 0),
                box("are available now in the guide", 117, 0, 338, 22, 1),
                box("under the documentation tab.", 12, 28, 239, 49, 1)
        }, 0, 1, 2),
        new Case("窄间距双栏", 1, 2, 1, new Box[] {
                box("Left column opening", 10, 0, 220, 20, 0),
                box("Right column opening", 228, 0, 451, 20, 1),
                box("Left column continues", 10, 26, 220, 46, 0),
                box("Right column continues", 228, 26, 451, 46, 1)
        }, 1, 3),
        new Case("标题紧接正文", 1, 2, 1, new Box[] {
                line("How to get started today", 0, 247, 0),
                line("The guide explains each step in detail", 26, 299, 1),
                line("and includes an example.", 52, 205, 1)
        }, 1, 2),
        new Case("点击横向错开的行", 2, 2, 1, new Box[] {
                line("A note in the first area", 0, 177, 0),
                line("ends near the next area.", 22, 171, 0),
                box("The next paragraph starts here", 195, 40, 435, 60, 0),
                box("and continues on the following line.", 195, 66, 470, 86, 0)
        }, 2, 3),
        new Case("超短点击段扩一次", 0, 1, 0, new Box[] {
                line("It was", 0, 58, 0),
                line("hard to follow the road through the fog", 24, 301, 1),
                line("until the lights came on.", 50, 200, 1)
        }, 0, 1, 2),
        new Case("用户名和已标记元数据", 1, 2, 1, new Box[] {
                line("Eastondagoat5843", 0, 213, 0),
                line("I’m sorry but I missed that", 23, 253, 1),
                line("when the video first played.", 49, 250, 1),
                new Box("13h Reply", 10, 73, 127, 93, 1, true)
        }, 1, 2),
        new Case("超长段保留点击片段", 19, 2, 1, oversizedParagraph(), range(17, 20)),
        new Case("紧密续行被拆成两块", 2, 1, 0, new Box[] {
                line("The report explains the issue in detail", 0, 280, 0),
                line("before moving on to the most likely cause", 26, 290, 0),
                line("and walks through a reproducible example", 52, 285, 1),
                line("with the steps listed in the appendix.", 78, 263, 1)
        }, 0, 1, 2, 3),
        new Case("段尾专有名词单独成块", 0, 1, 0, new Box[] {
                line("The path leads all the way to the coast", 0, 440, 0),
                line("and ends at the ferry stop in", 34, 351, 0),
                line("Portland.", 68, 99, 1)
        }, 0, 1, 2),
        new Case("标题不并入完整段", 2, 2, 1, new Box[] {
                line("The path leads all the way to the coast", 0, 440, 0),
                line("and ends at the ferry stop.", 34, 351, 0),
                line("Next", 68, 72, 1)
        }, 2)
    };

    static int count() {
        return CASES.length + 8;
    }

    static List<String> failures() {
        List<String> failures = new ArrayList<>();
        for (int i = 0; i < CASES.length; i++) {
            Case sample = CASES[i];
            OcrSegmenter.Result actual = OcrSegmenter.segment(sample.boxes, sample.click);
            int[] lines = new int[actual.index < 0 ? 0 : actual.paragraphs.get(actual.index).size()];
            for (int j = 0; j < lines.length; j++)
                lines[j] = sample.boxes.indexOf(actual.paragraphs.get(actual.index).get(j));
            if (sample.paragraphCount != actual.paragraphs.size() || sample.selectedIndex != actual.index
                    || !Arrays.equals(sample.selectedLines, lines)) {
                failures.add(String.format(Locale.ROOT, "%02d %s\n预期 %d 段，命中 %d，行 %s\n实际 %d 段，命中 %d，行 %s",
                        i + 1, sample.name, sample.paragraphCount, sample.selectedIndex,
                        Arrays.toString(sample.selectedLines), actual.paragraphs.size(), actual.index,
                        Arrays.toString(lines)));
            }
        }
        List<Box> body = Arrays.asList(
                line("A line near the top of the paragraph", 0, 245, 0),
                line("followed by another line of the same paragraph.", 35, 300, 0));
        int click = OcrSegmenter.lineAt(body, 130, 30, 4);
        OcrSegmenter.Result actual = OcrSegmenter.segment(body, click);
        if (click != 1 || actual.paragraphs.size() != 1 || actual.index != 0) {
            failures.add(String.format(Locale.ROOT,
                    "正文行间点选\n预期 1 段，命中 0，行 1\n实际 %d 段，命中 %d，行 %d",
                    actual.paragraphs.size(), actual.index, click));
        }
        checkItems(failures);
        return failures;
    }

    private static void checkItems(List<String> failures) {
        Box author = new Box("@reader42 3w ago", 10, 24, 201, 44, 1, true);
        Box text = line("The body of the clicked comment", 51, 253, 1);
        Box action = new Box("4 replies", 10, 81, 83, 101, 2, true);
        List<Box> comment = Arrays.asList(new Box("Comments", 10, 0, 142, 20, 0, true),
                author, text, action, line("The next comment", 115, 175, 3));
        List<Box> selected = OcrItem.at(comment, text, 220);
        if (selected == null || !selected.equals(Arrays.asList(text))) {
            failures.add("独立评论\n预期只选评论正文 1 行\n实际 " + (selected == null ? 0 : selected.size()) + " 行");
        }
        if (OcrSegmenter.lineAt(comment, 33, 88, 20) != OcrSegmenter.BLOCKED) {
            failures.add("点击回复数不应吸附邻近正文");
        }

        Box first = line("The first paragraph of the post.", 30, 279, 1);
        Box second = line("The second paragraph stays separate.", 78, 311, 2);
        List<Box> post = Arrays.asList(new Box("@writer 25 Nov", 10, 0, 156, 20, 0, true),
                first, second, line("Q3.6K t778", 110, 125, 3),
                new Box("@next 24 Nov", 10, 156, 159, 176, 4, true));
        selected = OcrItem.at(post, second, 240);
        int paragraphs = selected == null ? 0 : OcrSegmenter.segment(selected, 1, true).paragraphs.size();
        if (selected == null || !selected.equals(Arrays.asList(first, second)) || paragraphs != 2) {
            failures.add("完整短帖\n预期 2 段，保留段落边界\n实际 " + paragraphs + " 段");
        }
        Box mention = line("Ask @reader", 32, 149, 1);
        List<Box> tagged = Arrays.asList(post.get(0), mention, second);
        selected = OcrItem.at(tagged, second, 0, 130, true);
        if (selected == null || !selected.equals(Arrays.asList(mention, second))) {
            failures.add("正文中的 @ 提及不应成为第二个作者栏");
        }
        if (OcrItem.at(post.subList(1, post.size()), second, 240) != null) {
            failures.add("开头未显示\n预期回退到单段\n实际被判成完整条目");
        }
        Box name = line("Tibo", 2, 61, 0);
        List<Box> card = Arrays.asList(name, first, second);
        selected = OcrItem.at(card, second, 0, 122, true);
        if (selected == null || !selected.equals(Arrays.asList(first, second))) {
            failures.add("作者账号漏识\n预期保留两段正文，排除残留昵称");
        }
        Box adjacentPost = line("The beginning of a different post.", 172, 329, 3);
        List<Box> missingBoundary = Arrays.asList(post.get(0), first, second, adjacentPost, line("3.6K", 204, 68, 4));
        if (OcrItem.at(missingBoundary, second, 330) != null) {
            failures.add("帖间标记同时漏识\n预期相距过远的正文回退到单段");
        }
    }

    public static void main(String[] args) {
        List<String> failures = failures();
        System.out.println((count() - failures.size()) + " / " + count() + " 通过");
        for (String failure : failures) System.out.println(failure);
        if (!failures.isEmpty()) throw new AssertionError("OCR segmentation regression");
    }

    private static Box box(String text, int left, int top, int right, int bottom, int block) {
        return new Box(text, left, top, right, bottom, block);
    }

    private static Box line(String text, int top, int right, int block) {
        return box(text, 10, top, right, top + 20, block);
    }

    private static Box[] longParagraph() {
        Box[] boxes = new Box[40];
        for (int i = 0; i < 16; i++) {
            boxes[i] = box("A widely spaced line of the main paragraph " + i, 10, i * 34, 321, i * 34 + 18, 0);
        }
        for (int i = 16; i < boxes.length; i++) {
            int top = 545 + (i - 16) * 14;
            boxes[i] = box("Smaller and denser neighboring text " + i, 10, top, 249, top + 12, 1);
        }
        return boxes;
    }

    private static Box[] oversizedParagraph() {
        Box[] boxes = new Box[20];
        char[] contents = new char[340];
        Arrays.fill(contents, 'a');
        for (int i = 0; i < boxes.length; i++) {
            boxes[i] = line(new String(contents), i * 26, 318, 0);
        }
        return boxes;
    }

    private static int[] range(int start, int end) {
        int[] indexes = new int[end - start];
        for (int i = 0; i < indexes.length; i++) indexes[i] = start + i;
        return indexes;
    }
}
