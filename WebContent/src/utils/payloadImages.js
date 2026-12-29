// An <img> whose src is not a stored screenshot, an inline image or an
// absolute web address is never a picture. Typed in the Markdown tab it is
// an example payload quoted in a finding, such as
// <img src=a onerror=alert(1)>. The editor would turn it into an image and
// keep only its src, so the handler is lost before the text is saved.
// keepPayloadImagesAsText makes the editor keep such a tag as the text that
// was typed. The server applies the same rule on save
// (FSUtils.sanitizeHTML).
const ONE_IMG_TAG = /^\s*<img\b[^>]*>\s*$/i;
const PICTURE_SRC = /\ssrc\s*=\s*["']?\s*(?:getImage\?|data:image\/|https?:\/\/)[^"'>\s]/i;

export function isPayloadImage(html) {
    return typeof html === 'string' && ONE_IMG_TAG.test(html) && !PICTURE_SRC.test(html);
}

// The editor has no option for this, so its Markdown-to-WYSIWYG converters
// for raw HTML are wrapped. If a later version of the editor no longer has
// them, nothing is wrapped and the editor behaves as it does without this.
export function keepPayloadImagesAsText(editor) {
    const convertors = editor && editor.convertor && editor.convertor.toWwConvertors;
    if (!convertors) {
        return;
    }
    const inline = convertors.htmlInline;
    if (typeof inline === 'function') {
        convertors.htmlInline = function (state, node, ...rest) {
            if (isPayloadImage(node.literal)) {
                state.addText(node.literal);
                return;
            }
            return inline.call(this, state, node, ...rest);
        };
    }
    // a tag alone on its line is a block of raw HTML, not inline
    const block = convertors.htmlBlock;
    if (typeof block === 'function') {
        convertors.htmlBlock = function (state, node, ...rest) {
            if (isPayloadImage(node.literal)) {
                state.openNode(state.schema.nodes.paragraph);
                state.addText(node.literal.trim());
                state.closeNode();
                return;
            }
            return block.call(this, state, node, ...rest);
        };
    }
}
