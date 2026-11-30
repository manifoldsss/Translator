package app.wordlens.reader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.Bundle;
import android.text.InputType;
import android.widget.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DateFormat;
import java.util.Date;

public final class HistoryActivity extends Activity {
    /** 开箱可用的参考单价：人民币 / 百万 token。 */
    private static final double DEFAULT_INPUT = 2.0;
    private static final double DEFAULT_OUTPUT = 8.0;

    private Panel panel;
    private SharedPreferences prices;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        panel = new Panel(this,"查询历史与用量");
        prices = getSharedPreferences("model_prices", MODE_PRIVATE);
        render();
    }

    private void render() {
        panel.body.removeAllViews();
        panel.text("累计用量",22,true);
        panel.text("费用按「API 根地址 + 模型」的单价重算历史 token 得出，实际扣费以服务商账单为准。"
                +"未设置时使用参考价 输入 ¥"+trim(DEFAULT_INPUT)+" / 输出 ¥"+trim(DEFAULT_OUTPUT)
                +" 每百万 tokens。",14,false);
        TextView total = panel.text("",18,true);
        BigDecimal sum = BigDecimal.ZERO;
        Journal db = Journal.get(this);
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT base,model,input,output,unknowns FROM usage ORDER BY model",null)) {
            if (c.getCount()==0) panel.text("还没有已完成的查询。",16,false);
            while(c.moveToNext()) {
                String base=c.getString(0), model=c.getString(1);
                String key=base+"\n"+model;
                double[] rate=rateFor(key);
                long in=c.getLong(2), out=c.getLong(3);
                panel.text(model,18,true);
                panel.text(base+"\n输入 "+in+" · 输出 "+out+" tokens",15,false);
                if(c.getLong(4)>0) panel.text(c.getLong(4)+" 次响应缺少完整用量",14,false);
                BigDecimal cost=BigDecimal.valueOf(in).multiply(BigDecimal.valueOf(rate[0]))
                        .add(BigDecimal.valueOf(out).multiply(BigDecimal.valueOf(rate[1])))
                        .movePointLeft(6);
                panel.text("该模型累计估算 ≈ ¥"+cost.setScale(4,RoundingMode.HALF_UP).toPlainString()
                        +"  （单价 ¥"+trim(rate[0])+" / ¥"+trim(rate[1])+"）",16,true);
                panel.action("调整单价",v->editPrices(key,rate));
                sum=sum.add(cost);
            }
        }
        if (sum.signum()>0) total.setText("累计估算 ≈ ¥"+sum.setScale(2,RoundingMode.HALF_UP).toPlainString());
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

    private double[] rateFor(String key) {
        return new double[]{
                prices.getFloat(key+"/in",(float)DEFAULT_INPUT),
                prices.getFloat(key+"/out",(float)DEFAULT_OUTPUT)};
    }

    private static String trim(double value) {
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
    }

    private void editPrices(String key, double[] current) {
        LinearLayout fields=new LinearLayout(this);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(panel.dp(20),0,panel.dp(20),0);
        EditText in=priceField(fields,"输入单价",trim(current[0]));
        EditText out=priceField(fields,"输出单价",trim(current[1]));
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("人民币 / 百万 tokens").setView(fields)
                .setNegativeButton("取消",null)
                .setNeutralButton("恢复默认",null)
                .setPositiveButton("保存",null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v->{
            prices.edit().remove(key+"/in").remove(key+"/out").apply();
            dialog.dismiss();render();
        });
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String a=in.getText().toString().trim(), b=out.getText().toString().trim();
            String pattern="[0-9]{1,9}(\\.[0-9]{1,9})?";
            if(!a.matches(pattern)){in.setError("请输入非负单价");return;}
            if(!b.matches(pattern)){out.setError("请输入非负单价");return;}
            prices.edit().putFloat(key+"/in",Float.parseFloat(a))
                    .putFloat(key+"/out",Float.parseFloat(b)).apply();
            dialog.dismiss();render();
        });
    }

    private EditText priceField(LinearLayout parent,String label,String value) {
        TextView title=new TextView(this); title.setText(label);parent.addView(title);
        EditText field=new EditText(this);
        field.setSingleLine();field.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(value);parent.addView(field);return field;
    }

    private void showRecord(long id) {
        try(Cursor c=Journal.get(this).getReadableDatabase().rawQuery("SELECT source,answer FROM history WHERE id=?",new String[]{Long.toString(id)})) {
            if(c.moveToFirst()) new AlertDialog.Builder(this).setTitle("查询记录")
                    .setMessage(c.getString(0)+"\n\n"+c.getString(1)).setPositiveButton("关闭",null).show();
            else render();
        }
    }
}