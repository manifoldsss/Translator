package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.database.Cursor;
import android.os.Bundle;
import android.widget.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DateFormat;
import java.util.Date;

public final class HistoryActivity extends Activity {
    /** 内置参考单价：人民币 / 百万 token。只用于粗略估算，实际以服务商账单为准。 */
    private static final double INPUT_PRICE = 2.0;
    private static final double OUTPUT_PRICE = 8.0;

    private Panel panel;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        panel = new Panel(this,"查询历史与用量");
        render();
    }

    private void render() {
        panel.body.removeAllViews();
        panel.text("累计用量",22,true);
        panel.text("费用按内置参考价 输入 ¥"+trim(INPUT_PRICE)+" / 输出 ¥"+trim(OUTPUT_PRICE)
                +" 每百万 tokens 估算，实际扣费以服务商账单为准。",14,false);
        TextView total = panel.text("",18,true);
        BigDecimal priced = BigDecimal.ZERO;
        Journal db = Journal.get(this);
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT base,model,input,output,unknowns FROM usage ORDER BY model",null)) {
            if (c.getCount()==0) panel.text("还没有已完成的查询。",16,false);
            while(c.moveToNext()) {
                String base=c.getString(0), model=c.getString(1);
                long in=c.getLong(2), out=c.getLong(3);
                panel.text(model,18,true);
                panel.text(base+"\n输入 "+in+" · 输出 "+out+" tokens",15,false);
                if(c.getLong(4)>0) panel.text(c.getLong(4)+" 次响应缺少完整用量",14,false);
                BigDecimal cost=BigDecimal.valueOf(in).multiply(BigDecimal.valueOf(INPUT_PRICE))
                        .add(BigDecimal.valueOf(out).multiply(BigDecimal.valueOf(OUTPUT_PRICE)))
                        .movePointLeft(6);
                panel.text("本次估算 ≈ ¥"+cost.setScale(4,RoundingMode.HALF_UP).toPlainString(),16,true);
                priced=priced.add(cost);
            }
        }
        if (priced.signum()>0) total.setText("合计估算 ≈ ¥"+priced.setScale(2,RoundingMode.HALF_UP).toPlainString());
        else total.setVisibility(android.view.View.GONE);

        panel.text("最近 100 条查询",22,true);
        try (Cursor c=db.getReadableDatabase().rawQuery("SELECT source,mode,model,at,id FROM history ORDER BY id DESC",null)) {
            while(c.moveToNext()) {
                String source=c.getString(0), mode=c.getString(1);
                int offset=Integer.parseInt(mode.substring(0,mode.indexOf('/')));
                String label=offset<0?source:new Selection(source).wordAt(offset);
                if(label.length()>72) label=label.substring(0,72)+"…";
                long id=c.getLong(4);
                panel.action(label+"\n"+(mode.contains("/study")?"详细学习 · ":"")+c.getString(2)+" · "+
                        DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(c.getLong(3))),v->showRecord(id));
            }
        }
    }

    private static String trim(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private void showRecord(long id) {
        try(Cursor c=Journal.get(this).getReadableDatabase().rawQuery("SELECT source,answer FROM history WHERE id=?",new String[]{Long.toString(id)})) {
            if(c.moveToFirst()) new AlertDialog.Builder(this).setTitle("查询记录")
                    .setMessage(c.getString(0)+"\n\n"+c.getString(1)).setPositiveButton("关闭",null).show();
            else render();
        }
    }
}