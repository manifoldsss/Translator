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
    private Panel panel;
    private SharedPreferences prices;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        panel = new Panel(this,"查询历史与用量");
        prices = getSharedPreferences("model_prices",MODE_PRIVATE);
        render();
    }
    private void render() {
        panel.body.removeAllViews();
        panel.text("累计用量",22,true);
        panel.text("按服务返回的 token 统计。费用按填写的人民币单价估算，实际扣费以服务商账单为准。",14,false);
        TextView total = panel.text("",18,true);
        BigDecimal priced = BigDecimal.ZERO;
        int unpriced = 0, configured = 0;
        Journal db = Journal.get(this);
        try (Cursor c = db.getReadableDatabase().rawQuery("SELECT base,model,input,output,unknowns FROM usage ORDER BY model",null)) {
            if (c.getCount()==0) panel.text("还没有已完成的查询。",16,false);
            while(c.moveToNext()) {
                String base=c.getString(0), model=c.getString(1), key=base+"\n"+model;
                long in=c.getLong(2), out=c.getLong(3);
                String p=prices.getString(key+"/in",""), q=prices.getString(key+"/out","");
                panel.text(model,18,true);
                panel.text(base+"\n输入 "+in+" · 输出 "+out+" tokens",15,false);
                if(c.getLong(4)>0) panel.text(c.getLong(4)+" 次响应缺少完整用量",14,false);
                if(!p.isEmpty() && !q.isEmpty()) {
                    BigDecimal cost=new BigDecimal(p).multiply(BigDecimal.valueOf(in))
                            .add(new BigDecimal(q).multiply(BigDecimal.valueOf(out))).movePointLeft(6);
                    panel.text("已知用量估算 ¥"+cost.setScale(6,RoundingMode.HALF_UP).toPlainString(),16,true);
                    priced=priced.add(cost);
                    configured++;
                } else unpriced++;
                panel.action("设置估算单价",v->editPrices(key,p,q));
            }
        }
        if (configured>0) total.setText("已定价用量合计 ¥"+priced.setScale(6,RoundingMode.HALF_UP).toPlainString()
                +(unpriced>0?" · 另有 "+unpriced+" 个模型待定价":""));
        else if(unpriced>0) total.setText("填写模型单价后显示费用估算");
        else total.setVisibility(android.view.View.GONE);
        panel.text("最近 100 条查询",22,true);
        try (Cursor c=db.getReadableDatabase().rawQuery("SELECT source,mode,model,at,id FROM history ORDER BY id DESC",null)) {
            while(c.moveToNext()) {
                String source=c.getString(0), mode=c.getString(1);
                int offset=Integer.parseInt(mode.substring(0,mode.indexOf('/')));
                String label=offset<0?source:new Selection(source).wordAt(offset);
                if(label.length()>72) label=label.substring(0,72)+"…";
                long id=c.getLong(4);
                panel.action(label+"\n"+(mode.endsWith("study")?"详细学习 · ":"")+c.getString(2)+" · "+
                        DateFormat.getDateTimeInstance(DateFormat.SHORT,DateFormat.SHORT).format(new Date(c.getLong(3))),v->showRecord(id));
            }
        }
    }
    private void showRecord(long id) {
        try(Cursor c=Journal.get(this).getReadableDatabase().rawQuery("SELECT source,answer FROM history WHERE id=?",new String[]{Long.toString(id)})) {
            if(c.moveToFirst()) new AlertDialog.Builder(this).setTitle("查询记录")
                    .setMessage(c.getString(0)+"\n\n"+c.getString(1)).setPositiveButton("关闭",null).show();
            else render();
        }
    }
    private void editPrices(String key,String p,String q) {
        LinearLayout fields=new LinearLayout(this); fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(panel.dp(20),0,panel.dp(20),0);
        EditText in=price(fields,"输入单价",p),out=price(fields,"输出单价",q);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("人民币 / 百万 tokens").setView(fields)
                .setNegativeButton("取消",null).setPositiveButton("保存",null).create();
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{
            String a=in.getText().toString().trim(), b=out.getText().toString().trim();
            String pattern="[0-9]{1,9}(\\.[0-9]{1,9})?";
            if(!a.matches(pattern)){in.setError("请输入非负单价");return;}
            if(!b.matches(pattern)){out.setError("请输入非负单价");return;}
            prices.edit().putString(key+"/in",a).putString(key+"/out",b).apply();
            dialog.dismiss();render();
        });
    }
    private EditText price(LinearLayout parent,String label,String value) {
        TextView title=new TextView(this); title.setText(label);parent.addView(title);
        EditText field=new EditText(this);
        field.setSingleLine();field.setInputType(InputType.TYPE_CLASS_NUMBER|InputType.TYPE_NUMBER_FLAG_DECIMAL);
        field.setText(value);parent.addView(field);return field;
    }
}
