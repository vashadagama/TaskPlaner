package app.model;
import  java.util.UUID;

public class TaskTag {
    private String name;
    private String colorHex;

    public TaskTag(String name, String colorHex){
        this.name = name;
        this.colorHex = colorHex;
    }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getColorHex(){ return colorHex; }
    public void setColorHex(String colorHex) { this.colorHex = colorHex; }

}
